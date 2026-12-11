package net.doudegua.entity.dto;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;

@Data
@TableName("db_customer")
public class Customer {

    @TableId(type = IdType.AUTO)
    Long id;

    String name;

    String phone;

    String city;

    /** 0普通 1银 2金 3钻石 */
    Integer level;

    Boolean vip;

    BigDecimal totalSpend;

    Date lastActiveAt;

    Date createdAt;
}
