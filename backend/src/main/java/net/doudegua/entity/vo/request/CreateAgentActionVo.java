package net.doudegua.entity.vo.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class CreateAgentActionVo {

    Long taskId;

    @NotBlank(message = "动作类型不能为空")
    @Size(max = 32, message = "动作类型太长")
    String type;

    @Size(max = 2000, message = "动作内容最多 2000 字")
    String payload;
}
