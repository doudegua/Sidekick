package net.doudegua.agent;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * agent 运行时的装配。
 * <p>
 * 任务执行已经交给 RabbitMQ 消费者（见 AgentTaskListener），这里只保留
 * {@link DshAgentRunner}：它本身不依赖 Spring，方便单测直接 new，
 * Spring 这边只负责把配置属性交给它。
 */
@Configuration
public class AgentConfiguration {

    @Bean
    public DshAgentRunner dshAgentRunner(AgentDshProperties properties) {
        return new DshAgentRunner(properties);
    }
}
