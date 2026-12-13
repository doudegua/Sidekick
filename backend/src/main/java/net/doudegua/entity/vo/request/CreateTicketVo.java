package net.doudegua.entity.vo.request;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class CreateTicketVo {

    @NotNull(message = "客户不能为空")
    Long customerId;

    Long orderId;

    @NotBlank(message = "工单类型不能为空")
    String type;

    @Min(value = 1, message = "优先级最低 1")
    @Max(value = 3, message = "优先级最高 3")
    Integer priority = 1;

    @NotBlank(message = "工单内容不能为空")
    @Size(max = 512, message = "工单内容最多 512 字")
    String content;
}
