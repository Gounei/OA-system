package com.example.flowoa.service;

import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 同一事务内角标和看板失效去重。回滚保留旧值，提交完成后再通过原缓存管理器删除。 */
@Component
final class CounterEvictions {
    private static final Logger log = LoggerFactory.getLogger(CounterEvictions.class);
    private final CacheManager caches;

    CounterEvictions(CacheManager caches) {
        this.caches = caches;
    }

    void unread(Long user) {
        var batch = current();
        if (!batch.allUnread) batch.unread.add(user);
    }

    void allUnread() {
        current().allUnread = true;
    }

    void pending(Long user) {
        current().pending.add(user);
    }

    void dashboard(Long applicant, LocalDateTime changedAt) {
        var batch = current();
        batch.applicants.add(applicant);
        batch.months.add(YearMonth.from(changedAt));
    }

    // 使用当前事务的回调列表，挂起事务和独立事务不会共用名单。
    private Batch current() {
        for (var callback : TransactionSynchronizationManager.getSynchronizations()) {
            if (callback instanceof Batch batch) return batch;
        }
        var batch = new Batch();
        TransactionSynchronizationManager.registerSynchronization(batch);
        return batch;
    }

    private void invalidate(String name, Consumer<Cache> action) {
        try {
            action.accept(caches.getCache(name));
        } catch (RuntimeException ex) {
            // Redis 连接故障由原缓存管理器统一退避和恢复。单个键的意外异常不阻断其余计数。
            log.warn("缓存失效失败，继续处理其他计数。cache={}, reason={}", name, ex.getMessage());
        }
    }

    private final class Batch implements TransactionSynchronization {
        private final Set<Long> unread = new LinkedHashSet<>();
        private final Set<Long> pending = new LinkedHashSet<>();
        private final Set<Long> applicants = new LinkedHashSet<>();
        private final Set<YearMonth> months = new LinkedHashSet<>();
        private boolean allUnread;

        @Override
        public void afterCompletion(int status) {
            if (status != STATUS_COMMITTED) return;
            // 此时事务同步已经结束，Redis 的事务感知装饰器不会再次延迟删除。
            if (allUnread) invalidate(CacheNames.UNREAD_COUNTS, Cache::clear);
            else unread.forEach(id -> invalidate(CacheNames.UNREAD_COUNTS, cache -> cache.evict(id)));
            pending.forEach(id -> invalidate(CacheNames.PENDING_COUNTS, cache -> cache.evict(id)));
            if (applicants.isEmpty()) return;
            // 月末事务可能跨月提交。变更月和提交月的看板均含全时段总数。
            months.add(YearMonth.now());
            for (var month : months) {
                invalidate(CacheNames.DASHBOARD, cache -> cache.evict(CacheNames.dashboard(null, month)));
                for (Long id : applicants) {
                    invalidate(CacheNames.DASHBOARD, cache -> cache.evict(CacheNames.dashboard(id, month)));
                }
            }
        }
    }
}
