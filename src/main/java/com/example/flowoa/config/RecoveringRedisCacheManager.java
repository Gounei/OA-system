package com.example.flowoa.config;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.cache.RedisCache;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.cache.RedisCacheWriter;

/** 所有业务缓存共享退避窗口。恢复前先清除故障期间可能失效失败的本应用缓存。 */
public final class RecoveringRedisCacheManager extends RedisCacheManager {
    private static final Logger log = LoggerFactory.getLogger(RecoveringRedisCacheManager.class);
    private static final long BACKOFF = Duration.ofSeconds(3).toNanos();
    private volatile long retryAt;

    public RecoveringRedisCacheManager(RedisCacheWriter writer, RedisCacheConfiguration defaults,
                                       Map<String, RedisCacheConfiguration> configs) {
        super(writer, defaults, false, configs);
        setTransactionAware(true);
    }

    public boolean isRecovering() {
        return retryAt != 0;
    }

    private synchronized boolean recover() {
        if (!isRecovering()) return true;
        if (System.nanoTime() - retryAt < 0) return false;
        try {
            getCacheWriter().clean("recovery", (CacheConfig.KEY_PREFIX + "*").getBytes(StandardCharsets.UTF_8));
            retryAt = 0;
            log.info("Redis 已恢复，已清理故障期间的业务缓存");
            return true;
        } catch (RuntimeException ex) {
            retryAt = System.nanoTime() + BACKOFF;
            return false;
        }
    }

    private <T> T attempt(Supplier<T> operation) {
        if (isRecovering() && (System.nanoTime() - retryAt < 0 || !recover())) return null;
        try {
            return operation.get();
        } catch (RuntimeException ex) {
            retryAt = System.nanoTime() + BACKOFF;
            log.warn("Redis 缓存暂不可用，切换为数据库查询，3 秒后重试。原因为 {}", ex.getMessage());
            return null;
        }
    }

    // 保护实际读写，覆盖 Spring 在事务提交后延迟执行的失效操作。
    @Override
    protected RedisCache createRedisCache(String name, RedisCacheConfiguration config) {
        return new RedisCache(name, getCacheWriter(), config) {
            @Override
            protected Object lookup(Object key) {
                return attempt(() -> super.lookup(key));
            }

            @Override
            public void put(Object key, Object value) {
                attempt(() -> { super.put(key, value); return null; });
            }

            @Override
            public void evict(Object key) {
                attempt(() -> { super.evict(key); return null; });
            }

            @Override
            public void clear() {
                attempt(() -> { super.clear(); return null; });
            }
        };
    }
}
