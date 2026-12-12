package net.doudegua.entity.dto;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/**
 * 一条 agent 任务。
 * <p>
 * sessionId 是业务任务和 DSH 会话之间的映射键：一任务一会话，生成后就固定，
 * 后续要"继续问"就能用同一个 session 恢复上下文。
 */
@Data
@TableName("db_agent_task")
public class AgentTask {

    @TableId(type = IdType.AUTO)
    Long id;

    /** 发起人 db_account.id，查任务时用来做归属校验 */
    Integer userId;

    /** 数字员工预设 id（customer/operations），见 AgentPreset */
    String preset;

    /** DSH session id，提交时生成 */
    String sessionId;

    String prompt;

    /** 见 {@link AgentTaskStatus}，以字符串存库 */
    AgentTaskStatus status;

    String result;

    String errorCode;

    String errorMessage;

    Date createdAt;

    Date startedAt;

    Date finishedAt;
}
