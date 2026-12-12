package net.doudegua.service;

import jakarta.annotation.Resource;
import net.doudegua.entity.dto.AgentAction;
import net.doudegua.entity.dto.AgentTask;
import net.doudegua.entity.vo.request.CreateAgentActionVo;
import net.doudegua.mapper.AgentActionMapper;
import net.doudegua.mapper.AgentTaskMapper;
import org.springframework.stereotype.Service;

import java.util.Date;

/**
 * 记录数字员工给出的建议动作被采纳的情况。
 * <p>
 * 这是"分析 → 动作"闭环的落点，也是后面算采纳率的原始日志。
 * 校验任务归属：只能对自己发起的任务记动作。
 */
@Service
public class AgentActionService {

    @Resource
    AgentActionMapper agentActionMapper;

    @Resource
    AgentTaskMapper agentTaskMapper;

    /**
     * @return true 记录成功；false 表示任务不存在或不属于该用户
     */
    public boolean record(int userId, CreateAgentActionVo vo) {
        if (vo.getTaskId() == null) {
            return false;
        }
        AgentTask task = agentTaskMapper.selectById(vo.getTaskId());
        if (task == null || !Integer.valueOf(userId).equals(task.getUserId())) {
            return false;
        }
        AgentAction action = new AgentAction();
        action.setTaskId(vo.getTaskId());
        action.setUserId(userId);
        action.setType(vo.getType());
        action.setPayload(vo.getPayload());
        action.setCreatedAt(new Date());
        agentActionMapper.insert(action);
        return true;
    }
}
