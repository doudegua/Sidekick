package net.doudegua.controller;

import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import net.doudegua.entity.RestBean;
import net.doudegua.entity.dto.AgentTask;
import net.doudegua.entity.vo.request.CreateAgentTaskVo;
import net.doudegua.entity.vo.response.AgentTaskVo;
import net.doudegua.service.AgentTaskService;
import net.doudegua.utils.Const;
import org.springframework.web.bind.annotation.*;

/**
 * agent 任务接口。
 * <p>
 * 这一版是"同步编排 + 轮询查询"：提交立刻返回 taskId，后台线程池执行，
 * 前端拿 id 轮询详情。接 RabbitMQ 之后接口形状不变，变的是后台由谁执行。
 */
@RestController
@RequestMapping("/api/agent/task")
public class AgentTaskController {

    @Resource
    AgentTaskService agentTaskService;

    @PostMapping
    public RestBean<Long> submit(@RequestAttribute(Const.ATTR_USER_ID) int userId,
                                 @RequestBody @Valid CreateAgentTaskVo vo) {
        AgentTask task = agentTaskService.submit(userId, vo.getPrompt());
        return RestBean.success(task.getId());
    }

    @GetMapping("/{id}")
    public RestBean<AgentTaskVo> detail(@RequestAttribute(Const.ATTR_USER_ID) int userId,
                                        @PathVariable("id") long id) {
        AgentTask task = agentTaskService.find(userId, id);
        if (task == null) {
            // 不区分"不存在"和"不是你的"：否则 404/403 的差异会泄露任务 id 是否存在
            return RestBean.failure(404, "任务不存在");
        }
        return RestBean.success(new AgentTaskVo(task));
    }
}
