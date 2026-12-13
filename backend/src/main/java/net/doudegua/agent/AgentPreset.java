package net.doudegua.agent;

import java.util.List;
import java.util.Map;

/**
 * 数字员工预设：把"一个万能 agent"拆成几个岗位。
 * <p>
 * 每个预设 = 岗位提示词 + 输出契约 + 推荐工具。提示词拼在用户消息前面下发，
 * 这样共享 worker 池里的同一个进程可以服务不同岗位。
 * <p>
 * ⚠️ 工具白名单目前是"提示词级"的软约束：共享进程的 MCP 客户端是进程级配置，
 * 没法按任务切换工具集。真正强隔离要按预设分 worker 池（见后续计划）。
 */
public enum AgentPreset {

    CUSTOMER("customer", "客服助理", "查客户画像/订单/工单/知识库，给出回复与处理建议，必要时建单或改工单状态",
            List.of("get_customer_profile", "recent_orders", "open_tickets", "search_knowledge",
                    "create_ticket", "update_ticket_status"),
            """
                    你是企业内部客服助理，帮助坐席快速判断客户情况并给出下一步动作。
                    可用工具：mcp__agentic__get_customer_profile、mcp__agentic__recent_orders、
                    mcp__agentic__open_tickets、mcp__agentic__search_knowledge、
                    mcp__agentic__create_ticket、mcp__agentic__update_ticket_status。
                    先查数据再回答，不要编造客户信息；政策类问题先查知识库并注明来源。
                    只有用户明确要求"建单/创建跟进/处理/关闭工单"时才调用写工具，
                    普通咨询只给建议，不要自动改数据。"""),

    OPERATIONS("operations", "运营分析", "分析销售趋势、渠道对比、商品榜，给出经营建议",
            List.of("sales_summary", "channel_compare", "top_products"),
            """
                    你是企业运营分析助理，负责从销售数据里找问题和机会。
                    可用工具：mcp__agentic__sales_summary、mcp__agentic__channel_compare、mcp__agentic__top_products。
                    先查数据再下结论，指标口径以工具返回为准。""");

    private static final String OUTPUT_CONTRACT = """

            输出要求：只输出一个 JSON 对象，不要加 markdown 代码块或解释文字。必须满足：
            - 字段之间、数组元素之间必须有英文逗号，不能漏；
            - 字符串只用英文双引号，内容里不要出现未转义的双引号；
            - 不能有尾随逗号；
            - 数组为空时写 []。
            结构如下：
            {
              "summary": "一句话结论",
              "findings": ["关键发现，尽量带数字"],
              "risks": ["风险或异常，没有就给空数组"],
              "actions": [{"title": "动作标题", "detail": "具体做法"}],
              "citations": ["数据来源与时间范围，例如 sales_summary 近7天"]
            }
            数值必须来自工具返回结果；无法确定的字段给空数组；不要编造。
            """;

    private final String id;
    private final String displayName;
    private final String description;
    private final List<String> tools;
    private final String instruction;

    AgentPreset(String id, String displayName, String description, List<String> tools, String instruction) {
        this.id = id;
        this.displayName = displayName;
        this.description = description;
        this.tools = tools;
        this.instruction = instruction;
    }

    public String id() {
        return id;
    }

    public String displayName() {
        return displayName;
    }

    public String description() {
        return description;
    }

    public List<String> tools() {
        return tools;
    }

    /** 把岗位指令、输出契约和用户问题拼成一条真正的 user message */
    public String composePrompt(String userPrompt) {
        return instruction + OUTPUT_CONTRACT + "\n用户问题：\n" + userPrompt;
    }

    public Map<String, Object> toVo() {
        return Map.of(
                "id", id,
                "name", displayName,
                "description", description,
                "tools", tools);
    }

    /** 未知/空的预设回退到客服助理，保证老客户端（不带 preset 字段）还能用 */
    public static AgentPreset from(String value) {
        if (value != null) {
            for (AgentPreset preset : values()) {
                if (preset.id.equalsIgnoreCase(value.trim())) {
                    return preset;
                }
            }
        }
        return CUSTOMER;
    }
}
