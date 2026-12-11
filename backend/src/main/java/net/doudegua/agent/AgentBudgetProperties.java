package net.doudegua.agent;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 成本限流参数。
 * <p>
 * 一个 B2B 部署里最贵的资源是模型调用：谁都能提任务，token 账单是全部门一起付的。
 * 这里用两个粗但够用的闸门：
 * <ul>
 *   <li>每人每日 token 预算：按自然日累加，超了直接拒绝提交；</li>
 *   <li>提交最小间隔：同一用户 N 秒内只能提一次，防手抖和脚本刷。</li>
 * </ul>
 * 精确到"这一轮花了多少"靠 DSH 的 usage；不给用量统计做二次推断。
 */
@Data
@ConfigurationProperties(prefix = "agent.budget")
public class AgentBudgetProperties {

    /** 每人每日 token 预算，默认 20 万（约几十次普通问答） */
    private long dailyTokens = 200_000;

    /** 同一用户两次提交任务的最小间隔（秒） */
    private int taskMinIntervalSeconds = 2;

    /** 计数键保留天数：跨天后旧键自然过期，不用清理任务 */
    private int counterTtlDays = 2;
}
