package net.doudegua.agent;

import java.util.Map;

/**
 * 一条要推给前端的 agent 事件。
 * <p>
 * 只保留"讲得清楚过程"的字段，不整包转发 DSH 原始事件：
 * 原始帧里既有内部 request/header、session 元数据，也体积很大；
 * 前端要的是"现在到哪一步了、调了什么工具、结果是什么、最后成功没有"。
 *
 * @param at   发生时间（epoch ms），前端可以用来算相对耗时
 * @param type 事件类型，前端按这个 switch
 * @param data 事件负载，键随 type 变化
 */
public record AgentEvent(long at, String type, Map<String, Object> data) {

    public static AgentEvent of(String type, Map<String, Object> data) {
        return new AgentEvent(System.currentTimeMillis(), type, data);
    }
}
