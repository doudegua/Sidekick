package net.doudegua.entity.dto;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

@Data
@TableName("db_service_ticket")
public class ServiceTicket {

    @TableId(type = IdType.AUTO)
    Long id;

    Long customerId;

    Long orderId;

    /** 咨询/物流/售后/投诉 */
    String type;

    /** OPEN/PROCESSING/RESOLVED/CLOSED */
    String status;

    /** 1低 2中 3高 */
    Integer priority;

    String content;

    String assignee;

    Date createdAt;

    Date updatedAt;
}
