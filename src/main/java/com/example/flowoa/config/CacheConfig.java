package com.example.flowoa.config;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.BatchStrategies;
import org.springframework.data.redis.cache.RedisCacheWriter;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.GenericJackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import com.example.flowoa.service.CacheNames;

/**
 * Redis 缓存配置。
 * <ul>
 *     <li>统一使用 oa:cache: 前缀，便于在 Redis 中识别和清理；</li>
 *     <li>不同业务使用不同 TTL，避免数据长期不一致；</li>
 *     <li>Redis 暂时不可用时降级为数据库访问，不中断业务；</li>
 *     <li>transactionAware 让缓存的写入和失效在事务提交后进行。</li>
 * </ul>
 */
@Configuration
@ConditionalOnProperty(name = "spring.cache.type", havingValue = "redis", matchIfMissing = true)
public class CacheConfig implements CachingConfigurer {

    public static final String KEY_PREFIX = "oa:cache:";

    private static final Logger log = LoggerFactory.getLogger(CacheConfig.class);

    private final RedisConnectionFactory connectionFactory;

    public CacheConfig(RedisConnectionFactory connectionFactory) {
        this.connectionFactory = connectionFactory;
    }

    @Bean
    @Override
    public RedisCacheManager cacheManager() {
        GenericJackson2JsonRedisSerializer valueSerializer = new GenericJackson2JsonRedisSerializer();
        RedisCacheConfiguration base = RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(Duration.ofMinutes(10))
                .disableCachingNullValues()
                .prefixCacheNameWith(KEY_PREFIX)
                .serializeKeysWith(RedisSerializationContext.SerializationPair.fromSerializer(new StringRedisSerializer()))
                .serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(valueSerializer));

        Map<String, RedisCacheConfiguration> configurations = new HashMap<>();
        configurations.put(CacheNames.DASHBOARD, base.entryTtl(Duration.ofMinutes(5)));
        configurations.put(CacheNames.FLOWS, base.entryTtl(Duration.ofMinutes(60)));
        configurations.put(CacheNames.DEPARTMENTS, base.entryTtl(Duration.ofMinutes(60)));
        configurations.put(CacheNames.UNREAD_COUNTS, base.entryTtl(Duration.ofMinutes(3)));
        configurations.put(CacheNames.PENDING_COUNTS, base.entryTtl(Duration.ofMinutes(2)));

        RedisCacheWriter writer = RedisCacheWriter.nonLockingRedisCacheWriter(
                connectionFactory, BatchStrategies.scan(500));
        return new RecoveringRedisCacheManager(writer, base, configurations);
    }

    @Bean
    @Override
    public CacheErrorHandler errorHandler() {
        return new CacheErrorHandler() {
            @Override
            public void handleCacheGetError(RuntimeException exception, Cache cache, Object key) {
                logCacheError("读取", cache, key, exception);
            }

            @Override
            public void handleCachePutError(RuntimeException exception, Cache cache, Object key, Object value) {
                logCacheError("写入", cache, key, exception);
            }

            @Override
            public void handleCacheEvictError(RuntimeException exception, Cache cache, Object key) {
                logCacheError("淘汰", cache, key, exception);
            }

            @Override
            public void handleCacheClearError(RuntimeException exception, Cache cache) {
                logCacheError("清空", cache, "*", exception);
            }
        };
    }

    private void logCacheError(String operation, Cache cache, Object key, RuntimeException exception) {
        log.warn("Redis 缓存{}失败，已降级为数据库访问。cache={}, key={}, reason={}",
                operation, cache == null ? "-" : cache.getName(), key, exception.getMessage());
    }
}
