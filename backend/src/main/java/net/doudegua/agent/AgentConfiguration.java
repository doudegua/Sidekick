package net.doudegua.agent;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * agent 运行时的装配。
 * <p>
 * {@link DshAgentRunner} 本身不依赖 Spring，方便单测直接 new；
 * Spring 这边只负责把配置属性交给它。
 */
@Configuration
public class AgentConfiguration {

    @Bean
    public DshAgentRunner dshAgentRunner(AgentDshProperties properties) {
        return new DshAgentRunner(properties);
    }
}
