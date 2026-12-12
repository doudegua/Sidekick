package net.doudegua.entity.dto;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * agent 建议动作的落地记录。
 * <p>
 * 数字员工的输出里带"建议动作"，坐席点按钮就写一条这里：
 * 这是把"分析"变成"可追踪动作"的最小实现，也是之后做效果归因的日志基础。
 */
@Data
@TableName("db_agent_action")
public class AgentAction {

    @TableId(type = IdType.AUTO)
    Long id;

    Long taskId;

    Integer userId;

    /** follow_up / copy_reply / research / other */
    String type;

    String payload;

    Date createdAt;
}
