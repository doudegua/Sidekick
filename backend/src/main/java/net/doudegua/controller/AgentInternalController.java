package net.doudegua.controller;

import jakarta.annotation.Resource;
import net.doudegua.entity.RestBean;
import net.doudegua.service.AgentInternalQueryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 内部只读接口，给 MCP server 调。
 * <p>
 * 鉴权走服务令牌（X-Agent-Token，见 AgentInternalAuthFilter），不是用户 JWT：
 * agent 异步执行时没有用户身份，它在系统里的身份就是"后端自己"。
 * 用户归属通过 db_agent_task.user_id 审计，工具本身不接触用户凭据。
 * <p>
 * 这些接口不出公网：部署时 nginx 只转发 /api/**，/internal/** 到不了浏览器。
 */
@RestController
@RequestMapping("/internal/agent")
public class AgentInternalController {

    @Resource
    AgentInternalQueryService queryService;

    @GetMapping("/users")
    public RestBean<List<Map<String, Object>>> users(@RequestParam("keyword") String keyword,
                                                     @RequestParam(value = "limit", defaultValue = "10") int limit) {
        return RestBean.success(queryService.findUsers(keyword, limit));
    }

    @GetMapping("/tasks")
    public RestBean<List<Map<String, Object>>> tasks(@RequestParam(value = "status", required = false) String status,
                                                     @RequestParam(value = "limit", defaultValue = "10") int limit) {
        return RestBean.success(queryService.findTasks(status, limit));
    }

    @GetMapping("/account/{uid}")
    public RestBean<Map<String, Object>> account(@PathVariable("uid") int uid) {
        Map<String, Object> snapshot = queryService.findAccountSnapshot(uid);
        if (snapshot == null) {
            return RestBean.failure(404, "账号不存在");
        }
        return RestBean.success(snapshot);
    }
}
