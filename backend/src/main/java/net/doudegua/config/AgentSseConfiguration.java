package net.doudegua.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/**
 * SSE 用的 Redis 订阅容器。
 * <p>
 * 每个 SSE 连接在请求里动态 addMessageListener 到自己的任务频道，
 * 结束/超时再摘掉；容器本身是单例，连接复用。
 */
@Configuration
public class AgentSseConfiguration {

    @Bean
    public RedisMessageListenerContainer agentEventListenerContainer(RedisConnectionFactory connectionFactory) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        return container;
    }
}
