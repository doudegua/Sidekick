package net.doudegua.controller;

import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import net.doudegua.entity.RestBean;
import net.doudegua.entity.vo.request.CreateAgentActionVo;
import net.doudegua.service.AgentActionService;
import net.doudegua.utils.Const;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 数字员工建议动作的采纳记录。前端结果卡片上的按钮调这里。
 */
@RestController
@RequestMapping("/api/agent/action")
public class AgentActionController {

    @Resource
    AgentActionService agentActionService;

    @PostMapping
    public RestBean<Void> record(@RequestAttribute(Const.ATTR_USER_ID) int userId,
                                 @RequestBody @Valid CreateAgentActionVo vo) {
        if (!agentActionService.record(userId, vo)) {
            return RestBean.failure(404, "任务不存在");
        }
        return RestBean.success();
    }
}
