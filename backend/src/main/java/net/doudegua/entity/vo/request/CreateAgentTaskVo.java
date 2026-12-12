package net.doudegua.entity.vo.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class CreateAgentTaskVo {

    @NotBlank(message = "任务内容不能为空")
    @Size(max = 4000, message = "任务内容最多 4000 字")
    String prompt;

    /** 数字员工预设；为空时回退到客服助理 */
    String preset;
}
