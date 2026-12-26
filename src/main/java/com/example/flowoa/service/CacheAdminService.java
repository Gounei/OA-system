package com.example.flowoa.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.HashMap;
import org.springframework.data.redis.core.ScanOptions;
import com.example.flowoa.config.RecoveringRedisCacheManager;

import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import com.example.flowoa.config.CacheConfig;
import com.example.flowoa.domain.Employee;
import com.example.flowoa.dto.CacheInfo;
import com.example.flowoa.dto.CacheOverview;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.EmployeeRepository;

/**
 * 缓存治理服务：展示 Redis 运行指标、各缓存键数量，支持按缓存名称清理。
 */
@Service
public class CacheAdminService {

    private static final Map<String, CacheMeta> CACHE_METAS = new LinkedHashMap<>();

    static {
        CACHE_METAS.put(CacheNames.DASHBOARD,
                new CacheMeta("看板统计", "分开缓存公司与个人汇总数据", 5));
        CACHE_METAS.put(CacheNames.FLOWS,
                new CacheMeta("审批流程", "按申请类型缓存流程节点与审批角色定义", 60));
        CACHE_METAS.put(CacheNames.DEPARTMENTS,
                new CacheMeta("部门选项", "部门下拉选项及负责人信息", 60));
        CACHE_METAS.put(CacheNames.UNREAD_COUNTS,
                new CacheMeta("未读消息数", "按员工缓存未读站内消息数量", 3));
        CACHE_METAS.put(CacheNames.PENDING_COUNTS,
                new CacheMeta("待办审批数", "按员工缓存待处理审批任务数量", 2));
    }

    private final CacheManager cacheManager;
    private final StringRedisTemplate redisTemplate;
    private final AuditService auditService;
    private final EmployeeRepository employeeRepository;

    public CacheAdminService(CacheManager cacheManager, StringRedisTemplate redisTemplate,
                             AuditService auditService, EmployeeRepository employeeRepository) {
        this.cacheManager = cacheManager;
        this.redisTemplate = redisTemplate;
        this.auditService = auditService;
        this.employeeRepository = employeeRepository;
    }

    public CacheOverview overview() {
        CacheOverview overview = new CacheOverview();
        boolean online = false;
        try {
            String pong = redisTemplate.execute((RedisCallback<String>) connection -> connection.ping());
            online = "PONG".equalsIgnoreCase(pong);
            if (online) {
                Properties info = redisTemplate.execute((RedisCallback<Properties>) connection -> {
                    return connection.serverCommands().info();
                });
                if (info != null) {
                    overview.setMemoryUsed(info.getProperty("used_memory_human", "-"));
                    overview.setConnectedClients(parseLong(info, "connected_clients"));
                    overview.setUptimeDays(parseLong(info, "uptime_in_days"));
                    overview.setHits(parseLong(info, "keyspace_hits"));
                    overview.setMisses(parseLong(info, "keyspace_misses"));
                    overview.setRedisVersion(info.getProperty("redis_version", "-"));
                }
            }
        } catch (RuntimeException ignored) {
            online = false;
        }
        overview.setOnline(online);

        Map<String, Long> counts = new HashMap<>();
        if (online) {
            var options = ScanOptions.scanOptions().match(CacheConfig.KEY_PREFIX + "*").count(500).build();
            try (var cursor = redisTemplate.scan(options)) {
                while (cursor.hasNext()) {
                    String key = cursor.next().substring(CacheConfig.KEY_PREFIX.length());
                    int separator = key.indexOf("::");
                    if (separator > 0) counts.merge(key.substring(0, separator), 1L, Long::sum);
                }
            } catch (RuntimeException ex) {
                counts.clear();
                overview.setOnline(false);
            }
        }
        List<CacheInfo> caches = new ArrayList<>();
        for (Map.Entry<String, CacheMeta> entry : CACHE_METAS.entrySet()) {
            long keyCount = counts.getOrDefault(entry.getKey(), 0L);
            CacheMeta meta = entry.getValue();
            caches.add(new CacheInfo(entry.getKey(), meta.label(), meta.description(), keyCount, meta.ttlMinutes()));
        }
        overview.setCaches(caches);
        return overview;
    }

    public void clear(String name, Long actorId) {
        CacheMeta meta = CACHE_METAS.get(name);
        if (meta == null) {
            throw new BusinessException("未知的缓存名称");
        }
        Cache cache = cacheManager.getCache(name);
        if (cache != null) {
            cache.clear();
        }
        checkAvailability();
        recordClear(actorId, "清空缓存「" + meta.label() + "」（" + name + "）");
    }

    public int clearAll(Long actorId) {
        for (String name : CACHE_METAS.keySet()) {
            Cache cache = cacheManager.getCache(name);
            if (cache != null) {
                cache.clear();
            }
        }
        checkAvailability();
        recordClear(actorId, "清空全部业务缓存（" + CACHE_METAS.size() + " 个缓存空间）");
        return CACHE_METAS.size();
    }

    private void checkAvailability() {
        if (cacheManager instanceof RecoveringRedisCacheManager manager && manager.isRecovering()) {
            throw new BusinessException("缓存服务暂不可用，恢复后会自动清理，请稍后重试");
        }
    }

    private void recordClear(Long actorId, String detail) {
        Employee actor = employeeRepository.getReferenceById(actorId);
        auditService.record(actor, "清空缓存", "缓存", null, detail);
    }

    private long parseLong(Properties properties, String key) {
        try {
            return Long.parseLong(properties.getProperty(key, "0"));
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    private record CacheMeta(String label, String description, long ttlMinutes) {
    }
}
