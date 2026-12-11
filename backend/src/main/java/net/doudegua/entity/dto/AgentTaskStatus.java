package net.doudegua.entity.dto;

/**
 * agent 任务状态机。
 * <p>
 * PENDING   已入库，还没被 worker 领走
 * RUNNING   worker 正在跑（DSH 子进程活着）
 * SUCCESS   这一轮正常结束，result 有内容
 * FAILED    模型/凭据/上下文等业务失败，errorCode 有值
 * TIMEOUT   超过任务超时，子进程已被杀
 * ERROR     进程或协议层面出错
 */
public enum AgentTaskStatus {
    PENDING,
    RUNNING,
    SUCCESS,
    FAILED,
    TIMEOUT,
    ERROR;

    public boolean isTerminal() {
        return this == SUCCESS || this == FAILED || this == TIMEOUT || this == ERROR;
    }
}
