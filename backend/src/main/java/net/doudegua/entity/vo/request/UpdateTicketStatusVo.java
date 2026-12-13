package net.doudegua.entity.vo.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class UpdateTicketStatusVo {

    @NotBlank(message = "目标状态不能为空")
    String status;

    @Size(max = 512, message = "备注最多 512 字")
    String note;
}
