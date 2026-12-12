package net.doudegua.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import net.doudegua.agent.AgentEvent;
import net.doudegua.agent.AgentEventPublisher;
import net.doudegua.entity.RestBean;
import net.doudegua.entity.dto.AgentTask;
import net.doudegua.entity.vo.request.CreateAgentTaskVo;
import net.doudegua.entity.vo.response.AgentTaskVo;
import net.doudegua.service.AgentTaskService;
import net.doudegua.utils.Const;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * agent 任务接口。
 * <p>
 * 提交立刻返回 taskId，后台由 MQ 消费者执行；查询有两个入口：
 * <ul>
 *   <li>{@code GET /{id}}：轮询单次快照，最简单，任何客户端都能用；</li>
 *   <li>{@code GET /{id}/stream}：SSE，实时推步骤、工具调用和最终结果。</li>
 * </ul>
 * SSE 只推"讲得清过程"的事件（步骤/工具/助手文本），不是 token 级增量：
 * DSH 的 SDK 协议只在一条 assistant 消息完成时下发整段文本。
 */
@Slf4j
@RestController
@RequestMapping("/api/agent/task")
public class AgentTaskController {

    /** SSE 连接上限。任务本身有 120 秒超时，留宽一点给网络慢的客户端。 */
    private static final long SSE_TIMEOUT_MS = 10 * 60 * 1000L;

    @Resource
    AgentTaskService agentTaskService;

    @Resource
    RedisMessageListenerContainer agentEventListenerContainer;

    @Resource
    ObjectMapper objectMapper;

    @PostMapping
    public RestBean<Long> submit(@RequestAttribute(Const.ATTR_USER_ID) int userId,
                                 @RequestBody @Valid CreateAgentTaskVo vo) {
        AgentTask task = agentTaskService.submit(userId, vo.getPrompt(), vo.getPreset());
        return RestBean.success(task.getId());
    }

    @GetMapping("/{id}")
    public RestBean<AgentTaskVo> detail(@RequestAttribute(Const.ATTR_USER_ID) int userId,
                                        @PathVariable("id") long id) {
        AgentTask task = agentTaskService.find(userId, id);
        if (task == null) {
            // 不区分"不存在"和"不是你的"：否则 404/403 的差异会泄露任务 id 是否存在
            return RestBean.failure(404, "任务不存在");
        }
        return RestBean.success(new AgentTaskVo(task));
    }

    /**
     * 任务事件流。
     * <p>
     * 先发一条 task/snapshot（从 DB 读当前状态），再订阅 Redis 频道推后续事件。
     * 订阅发生在快照之前，宁可客户端看到"重复的快照"也不漏掉早到的事件。
     * 收到 task/end 主动关闭连接，不让客户端干等到超时。
     */
    @GetMapping(path = "/{id}/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestAttribute(Const.ATTR_USER_ID) int userId,
                             @PathVariable("id") long id) {
        AgentTask task = agentTaskService.find(userId, id);
        if (task == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "任务不存在");
        }

        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        AtomicBoolean removed = new AtomicBoolean(false);
        ChannelTopic topic = new ChannelTopic(AgentEventPublisher.channel(id));

        MessageListener listener = (message, pattern) -> {
            String body = new String(message.getBody(), StandardCharsets.UTF_8);
            try {
                emitter.send(SseEmitter.event().name("agent").data(body));
            } catch (Exception e) {
                // 连接可能已经被客户端关掉：记一笔再收尾，别让异常冒进 Redis 监听线程
                log.warn("SSE 推送失败: taskId={}", id, e);
                emitter.completeWithError(e);
                return;
            }
            // 终态事件到了就关连接；否则客户端要一直等到超时
            if (body.contains("\"type\":\"task/end\"")) {
                emitter.complete();
            }
        };
        Runnable cleanup = () -> {
            if (removed.compareAndSet(false, true)) {
                agentEventListenerContainer.removeMessageListener(listener, topic);
            }
        };

        if (task.getStatus() != null && task.getStatus().isTerminal()) {
            sendSnapshot(emitter, task);
            emitter.complete();
            return emitter;
        }

        agentEventListenerContainer.addMessageListener(listener, topic);
        sendSnapshot(emitter, task);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(throwable -> cleanup.run());
        return emitter;
    }

    private void sendSnapshot(SseEmitter emitter, AgentTask task) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("id", task.getId());
        snapshot.put("status", task.getStatus() == null ? null : task.getStatus().name());
        snapshot.put("result", task.getResult());
        snapshot.put("errorCode", task.getErrorCode());
        snapshot.put("errorMessage", task.getErrorMessage());
        try {
            emitter.send(SseEmitter.event().name("agent")
                    .data(objectMapper.writeValueAsString(AgentEvent.of("task/snapshot", snapshot))));
        } catch (IOException e) {
            emitter.completeWithError(e);
        }
    }
}
