package net.doudegua.agent;

/**
 * 用户额度/频率超限。控制器把它翻译成 429，不吞成 500。
 */
public class AgentQuotaExceededException extends RuntimeException {

    public AgentQuotaExceededException(String message) {
        super(message);
    }
}
