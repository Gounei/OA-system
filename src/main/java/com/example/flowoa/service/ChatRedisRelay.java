package com.example.flowoa.service;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.VirtualThreadTaskExecutor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/** 多实例部署配置相同的 OA_CHAT_CHANNEL。Redis 频道不按库号隔离，各环境需使用不同名称。 */
@Component
@ConditionalOnProperty(name = "oa.chat.channel")
class ChatRedisRelay extends RedisMessageListenerContainer {
    private final String source = UUID.randomUUID().toString();
    private final StringRedisTemplate redis;
    private final String channel;

    ChatRedisRelay(StringRedisTemplate redis, @Value("${oa.chat.channel}") String channel, ChatUpdates updates) {
        this.redis = redis;
        this.channel = channel;
        setConnectionFactory(redis.getConnectionFactory());
        setTaskExecutor(new VirtualThreadTaskExecutor("chat-relay-"));
        addMessageListener((message, pattern) -> {
            String[] parts = new String(message.getBody(), StandardCharsets.UTF_8).split(":", 3);
            if (parts.length != 3 || source.equals(parts[0])) return;
            try {
                updates.changed(new ChatUpdates.Change(Long.parseLong(parts[1]), Long.parseLong(parts[2])));
            } catch (NumberFormatException ignored) {
                logger.debug("跳过非聊天事件");
            }
        }, new ChannelTopic(channel));
    }

    @Override
    public boolean isAutoStartup() { return false; }

    @EventListener(ApplicationReadyEvent.class)
    void connect() {
        // Redis 不可用时仍允许单机推送与定期补拉，不阻塞应用启动。
        if (!isActive()) return;
        Thread.startVirtualThread(() -> {
            try {
                start();
            } catch (RuntimeException error) {
                // 已连接后的重连由容器处理。首次启动失败须复位，再异步重试。
                stop();
                logger.warn("聊天事件频道暂不可用，已回退定期补拉，稍后重试");
                CompletableFuture.delayedExecutor(15, TimeUnit.SECONDS).execute(this::connect);
            }
        });
    }

    @TransactionalEventListener
    void relay(ChatUpdates.Change update) {
        if (!isListening()) return;
        Thread.startVirtualThread(() -> {
            try {
                redis.convertAndSend(channel, source + ":" + update.actor() + ":" + update.peer());
            } catch (RuntimeException error) {
                logger.debug("跨实例通知未送达，客户端将定期补拉", error);
            }
        });
    }
}
