package com.example.flowoa.config;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cache.CacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "management.endpoint.prometheus.enabled", havingValue = "true")
class CacheMetrics {
    @Bean
    MeterBinder cacheRecoveryMetric(CacheManager caches) {
        return registry -> {
            if (caches instanceof RecoveringRedisCacheManager recovery) {
                Gauge.builder("flowoa.cache.recovering", recovery, manager -> manager.isRecovering() ? 1 : 0)
                        .description("Redis cache operations falling back to the database")
                        .register(registry);
            }
        };
    }
}
