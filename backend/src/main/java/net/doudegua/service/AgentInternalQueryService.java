package net.doudegua.service;

import java.util.List;
import java.util.Map;

/**
 * 给 MCP server 用的只读查询能力。
 * <p>
 * 这些方法只服务内部接口（/internal/agent/**），返回的是给工具用的扁平结构，
 * 不复用面向用户的 VO：工具输出给模型看，字段越少、越直白越好，
 * 也顺带避免把密码这类字段带出去。
 */
public interface AgentInternalQueryService {

    /** 按用户名/邮箱模糊查账号，最多 limit 条 */
    List<Map<String, Object>> findUsers(String keyword, int limit);

    /** 按状态查最近任务，status 为空表示不过滤 */
    List<Map<String, Object>> findTasks(String status, int limit);

    /** 账号 + 资料的只读快照，uid 不存在返回 null */
    Map<String, Object> findAccountSnapshot(int uid);
}
