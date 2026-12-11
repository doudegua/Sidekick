package net.doudegua.agent;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * worker 池参数。
 * <p>
 * 一个 worker = 一个长期存活的 DSH 子进程；一个进程里可以并发跑多个 session。
 * 进程内存基线约 150MB（实测），会话增量很小，所以池化的收益是"省进程数和启动成本"，
 * 代价是进程内共享 workspace/持久 shell，且没有按会话取消的能力。
 * 这些取舍决定了下面的默认值都偏保守。
 */
@Data
@ConfigurationProperties(prefix = "agent.pool")
public class AgentPoolProperties {

    /** 是否启用池化；false 时回到"一任务一进程"（DshAgentRunner） */
    private boolean enabled = true;

    /** worker 数量（= 长期存活的 DSH 进程数） */
    private int workers = 2;

    /** 每个 worker 允许并发的会话数 */
    private int sessionsPerWorker = 4;

    /**
     * 一个 worker 处理满多少个会话后回收重建。
     * 协议没有按会话关闭，会话和 agent 会一直留在进程里；必须靠整进程回收。
     */
    private int recycleAfterSessions = 50;

    /** 拿 worker 并发许可的等待上限，超时按任务 ERROR 处理 */
    private Duration acquireTimeout = Duration.ofSeconds(60);
}
