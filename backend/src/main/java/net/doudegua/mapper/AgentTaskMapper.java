package net.doudegua.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import net.doudegua.entity.dto.AgentTask;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.util.Date;

@Mapper
public interface AgentTaskMapper extends BaseMapper<AgentTask> {

    /**
     * 抢占任务：只有 PENDING 能变成 RUNNING。
     * <p>
     * 这条 SQL 是"同一任务只跑一次"的唯一防线。MQ 重投、启动恢复重投、
     * 多实例同时消费，最后都落到这个条件更新上：返回 1 的消费者才算领到任务，
     * 返回 0 的直接跳过。用"先查状态再更新"会留一个检查-使用窗口，
     * 两个消费者可能同时通过检查（参考项目在点赞那里踩过同类问题）。
     */
    @Update("UPDATE db_agent_task SET status = 'RUNNING', started_at = NOW() "
            + "WHERE id = #{id} AND status = 'PENDING'")
    int claimRunning(@Param("id") long id);

    /**
     * 启动恢复：把"卡在 RUNNING 但开始时间早于阈值"的任务放回 PENDING。
     * <p>
     * 典型场景是 worker 在跑任务时被杀（重启、崩溃），DB 里留下 RUNNING。
     * 没有这一步，这些任务永远不会再被消费。阈值故意给得宽，
     * 避免把另一个实例正在跑的长任务抢回来。
     */
    @Update("UPDATE db_agent_task SET status = 'PENDING', started_at = NULL "
            + "WHERE status = 'RUNNING' AND started_at < #{before}")
    int resetStaleRunning(@Param("before") Date before);
}
