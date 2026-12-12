package net.doudegua.entity.vo.response;

import lombok.AllArgsConstructor;
import lombok.Data;
import net.doudegua.entity.dto.AgentTask;
import net.doudegua.entity.dto.AgentTaskStatus;

import java.util.Date;

/**
 * 任务详情。前端轮询这个接口拿状态和结果。
 */
@Data
@AllArgsConstructor
public class AgentTaskVo {

    Long id;
    String preset;
    String prompt;
    AgentTaskStatus status;
    String result;
    String errorCode;
    String errorMessage;
    Date createdAt;
    Date startedAt;
    Date finishedAt;

    public AgentTaskVo(AgentTask task) {
        this.id = task.getId();
        this.preset = task.getPreset();
        this.prompt = task.getPrompt();
        this.status = task.getStatus();
        this.result = task.getResult();
        this.errorCode = task.getErrorCode();
        this.errorMessage = task.getErrorMessage();
        this.createdAt = task.getCreatedAt();
        this.startedAt = task.getStartedAt();
        this.finishedAt = task.getFinishedAt();
    }
}
