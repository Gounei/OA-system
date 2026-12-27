package com.example.flowoa.service;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.annotation.PreDestroy;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** 只推送刷新提示。消息、回执和水印始终通过当前登录账号的同步接口读取。 */
@Component
public class ChatUpdates implements HttpSessionListener {
    // 0/0 为公共变化，员工/0 为群阅读进度，0/员工只通知该员工，员工/员工为私聊。
    record Change(long actor, long peer) {
        static final Change ALL = new Change(0, 0);
    }

    private static final int PING = 1, RECEIPT = 2, SYNC = 3;
    private final ConcurrentHashMap<Long, Set<Client>> users = new ConcurrentHashMap<>();
    private final AtomicInteger broadcast = new AtomicInteger();
    private final ScheduledExecutorService timer =
            Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("chat-updates").factory());
    private int ticks;

    public ChatUpdates() {
        timer.scheduleWithFixedDelay(this::flush, 250, 250, TimeUnit.MILLISECONDS);
    }

    public SseEmitter subscribe(Long actor, String sessionId) throws IOException {
        var stream = new SseEmitter(120_000L);
        var client = new Client(stream, sessionId);
        var active = users.compute(actor, (id, clients) -> {
            if (clients == null) clients = ConcurrentHashMap.newKeySet();
            if (clients.size() < 8) clients.add(client);
            return clients;
        });
        // 限制单账号前台连接，超出的页面由短轮询接管。
        if (!active.contains(client)) return null;
        Runnable remove = () -> users.computeIfPresent(actor, (id, clients) -> {
            clients.remove(client);
            return clients.isEmpty() ? null : clients;
        });
        stream.onCompletion(remove);
        stream.onError(error -> remove.run());
        stream.onTimeout(stream::complete);
        try {
            stream.send(SseEmitter.event().comment("ready").reconnectTime(3000));
            return stream;
        } catch (IOException | IllegalStateException e) {
            remove.run();
            throw e;
        }
    }

    @Override
    public void sessionDestroyed(HttpSessionEvent event) {
        String id = event.getSession().getId();
        users.values().forEach(clients -> clients.forEach(c -> {
            if (c.sessionId.equals(id)) c.stream.complete();
        }));
    }

    @TransactionalEventListener
    void changed(Change change) {
        if (change.actor > 0) signal(change.actor);
        if (change.peer > 0) signal(change.peer);
        else broadcast.accumulateAndGet(change.actor == 0 ? SYNC : RECEIPT, Math::max);
    }

    private void signal(long actor) {
        var clients = users.get(actor);
        if (clients != null) clients.forEach(c -> c.pending.set(SYNC));
    }

    // 短时间内多次已读和收发只需补拉一次。心跳用于尽早清除已离开的标签页。
    private void flush() {
        int next = broadcast.getAndSet(0);
        int global = next == 0 && ++ticks % 60 == 0 ? PING : next;
        users.values().forEach(clients -> clients.forEach(c -> c.flush(global)));
    }

    private static final class Client {
        private final SseEmitter stream;
        private final String sessionId;
        private final AtomicInteger pending = new AtomicInteger();
        private final AtomicBoolean writing = new AtomicBoolean();

        Client(SseEmitter stream, String sessionId) {
            this.stream = stream;
            this.sessionId = sessionId;
        }

        void flush(int global) {
            if (global > 0) pending.accumulateAndGet(global, Math::max);
            if (pending.get() == 0 || !writing.compareAndSet(false, true)) return;
            Thread.startVirtualThread(() -> {
                try {
                    int action = pending.getAndSet(0);
                    if (action == PING) stream.send(SseEmitter.event().comment("ping"));
                    else stream.send(action == SYNC ? "sync" : "receipt");
                } catch (IOException | IllegalStateException ignored) {
                    // 容器在写入失败后通知 onError/onCompletion。
                } finally {
                    writing.set(false);
                }
            });
        }
    }

    @PreDestroy
    void stop() {
        timer.shutdownNow();
        users.values().forEach(clients -> clients.forEach(c -> c.stream.complete()));
        users.clear();
    }
}
