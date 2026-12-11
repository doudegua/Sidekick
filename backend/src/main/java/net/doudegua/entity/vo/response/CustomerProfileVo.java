package net.doudegua.entity.vo.response;

import lombok.Data;
import net.doudegua.entity.dto.Customer;

import java.math.BigDecimal;
import java.util.Date;

/**
 * 客户画像（给前端和 agent 工具用）。
 * <p>
 * 手机号做脱敏：工具输出会给模型看，完整号码没必要进上下文，
 * 真要联系客户由坐席在前端完成。
 */
@Data
public class CustomerProfileVo {

    Long id;
    String name;
    String phone;
    String city;
    Integer level;
    Boolean vip;
    BigDecimal totalSpend;
    Date lastActiveAt;

    public CustomerProfileVo(Customer customer) {
        this.id = customer.getId();
        this.name = customer.getName();
        this.phone = maskPhone(customer.getPhone());
        this.city = customer.getCity();
        this.level = customer.getLevel();
        this.vip = customer.getVip();
        this.totalSpend = customer.getTotalSpend();
        this.lastActiveAt = customer.getLastActiveAt();
    }

    private static String maskPhone(String phone) {
        if (phone == null || phone.length() < 7) {
            return phone;
        }
        return phone.substring(0, 3) + "****" + phone.substring(phone.length() - 4);
    }
}
