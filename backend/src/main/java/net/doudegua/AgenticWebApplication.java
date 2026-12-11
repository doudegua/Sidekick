package net.doudegua;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * 启动类。
 * <p>
 * 这一版先只承担业务后端的启动：账号/认证骨架能跑、schema.sql 能建表。
 * agent 任务的消费者和调度器还没进来，所以暂时不开 {@code @EnableScheduling} ——
 * 等有第一个真正需要定时跑的组件（任务超时回收、会话清理）再加，
 * 免得现在留一个空转的调度线程池。
 */
@ConfigurationPropertiesScan
@SpringBootApplication
public class AgenticWebApplication {

    public static void main(String[] args) {
        SpringApplication.run(AgenticWebApplication.class, args);
    }

}
