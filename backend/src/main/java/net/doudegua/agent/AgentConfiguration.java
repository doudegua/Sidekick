package net.doudegua.agent;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * agent 运行时的装配。
 * <p>
 * {@link DshAgentRunner} 本身不依赖 Spring，方便单测直接 new；
 * Spring 这边只负责把配置属性和线程池交给它。
 */
@Configuration
public class AgentConfiguration {

    /**
     * 跑 agent 任务的线程池。
     * <p>
     * 一个任务 = 一个 DSH 子进程。池子大小就是"同时最多几个子进程"：
     * 每个进程大约占几百 MB（DSH 依赖树重），4 个已经不小了。
     * 队列不设上限是有意的：任务本身在库里，队列只决定"谁先跑"，
     * 满了应该先说清楚是拒绝还是排队，这一版选排队。
     */
    @Bean(name = "agentTaskExecutor", destroyMethod = "shutdownNow")
    public ExecutorService agentTaskExecutor() {
        AtomicInteger seq = new AtomicInteger();
        ThreadFactory factory = runnable -> {
            Thread thread = new Thread(runnable, "agent-task-" + seq.incrementAndGet());
            thread.setDaemon(false);
            return thread;
        };
        return Executors.newFixedThreadPool(4, factory);
    }

    @Bean
    public DshAgentRunner dshAgentRunner(AgentDshProperties properties) {
        return new DshAgentRunner(properties);
    }
}
