package net.doudegua.config;

import net.doudegua.agent.AgentMessageRecoverer;
import net.doudegua.agent.AgentMqConst;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.config.RetryInterceptorBuilder;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.boot.autoconfigure.amqp.SimpleRabbitListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * agent 任务的 RabbitMQ 拓扑。
 * <p>
 * 死信用默认交换机（{@code x-dead-letter-exchange=""}）+ 队列名当 routing key，
 * 不额外声明 exchange：项目里 mail 也是直接往队列发，少一个对象少一处配错的机会。
 * <p>
 * ⚠️ 队列参数一旦声明，之后修改会报 PRECONDITION_FAILED（给已有队列加/删参数），
 * 而 RabbitMQ 不会自动重建。改参数时要先删队列，或者换个新名字。
 */
@Configuration
public class AgentRabbitConfiguration {

    @Bean
    public Queue agentTaskQueue() {
        return QueueBuilder.durable(AgentMqConst.TASK_QUEUE)
                .withArgument("x-dead-letter-exchange", "")
                .withArgument("x-dead-letter-routing-key", AgentMqConst.TASK_DLQ)
                .build();
    }

    @Bean
    public Queue agentTaskDeadLetterQueue() {
        return QueueBuilder.durable(AgentMqConst.TASK_DLQ).build();
    }

    /**
     * agent 专用容器工厂，不去动 mail 的全局 listener 配置。
     * <p>
     * 并发上限 4：一个任务就是一个 DSH 子进程，每个进程约 150MB 内存，
     * 再加模型 API 的速率限制，开太大只会把队列变成内存压力。
     * prefetch=1：agent 任务动辄几秒到两分钟，预取多了只是在消费者内存里排队。
     * <p>
     * 重试策略：监听器抛异常（DB/MQ 这类基础设施问题）时本地重试 3 次、指数退避；
     * 重试耗尽后 {@code defaultRequeueRejected=false} 让它进死信，
     * <b>不会无限重投</b>（参考项目邮件队列实测过：无脑重投能让坏消息 5 秒打 16 次循环）。
     * 模型/凭据这类业务失败不抛异常，直接写终态 FAILED，不浪费重试次数。
     */
    @Bean("agentListenerContainerFactory")
    public SimpleRabbitListenerContainerFactory agentListenerContainerFactory(
            SimpleRabbitListenerContainerFactoryConfigurer configurer,
            ConnectionFactory connectionFactory,
            MessageConverter messageConverter,
            RabbitTemplate rabbitTemplate) {

        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        configurer.configure(factory, connectionFactory);
        factory.setMessageConverter(messageConverter);
        factory.setPrefetchCount(1);
        // 消费者线程数决定能同时有多少个任务在跑；池的总并发是
        // agent.pool.workers × sessions-per-worker，这里留到 4/8 才能把池子喂饱。
        factory.setConcurrentConsumers(4);
        factory.setMaxConcurrentConsumers(8);
        factory.setDefaultRequeueRejected(false);
        factory.setAdviceChain(RetryInterceptorBuilder.stateless()
                .maxAttempts(3)
                .backOffOptions(1_000, 2.0, 10_000)
                .recoverer(new AgentMessageRecoverer(rabbitTemplate))
                .build());
        return factory;
    }
}
