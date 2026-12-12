package net.doudegua.service;

import net.doudegua.entity.dto.AgentTask;

public interface AgentTaskService {

    /**
     * 落库并投递到 MQ，立刻返回。
     *
     * @return 已入库的任务（id 可用）；执行结果稍后通过 {@link #find} 查
     */
    AgentTask submit(int userId, String prompt, String preset);

    /**
     * 消费一条任务消息：抢占 -> 跑 DSH -> 写终态。
     * <p>
     * 由 MQ 消费者调用；单独抽出来是为了不经过 MQ 也能测。
     */
    void handle(long taskId);

    /**
     * 按 id 查任务，同时做归属校验：不是自己的任务一律当不存在。
     *
     * @return 任务；不存在或不属于该用户时返回 null
     */
    AgentTask find(int userId, long taskId);
}
