package net.doudegua.entity.dto;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

/** 工单操作审计记录，客服工作台的时间线就是它 */
@Data
@TableName("db_ticket_action")
public class TicketAction {

    @TableId(type = IdType.AUTO)
    Long id;

    Long ticketId;

    /** 0 表示 agent 自动执行 */
    Integer operatorId;

    /** CREATE/ASSIGN/TRANSITION */
    String action;

    String fromStatus;

    String toStatus;

    String note;

    Date createdAt;
}
