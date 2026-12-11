package net.doudegua.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import jakarta.annotation.Resource;
import net.doudegua.entity.dto.Account;
import net.doudegua.entity.dto.AccountProfile;
import net.doudegua.entity.dto.AgentTask;
import net.doudegua.entity.dto.AgentTaskStatus;
import net.doudegua.mapper.AccountMapper;
import net.doudegua.mapper.AccountProfileMapper;
import net.doudegua.mapper.AgentTaskMapper;
import net.doudegua.service.AgentInternalQueryService;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 内部只读查询。字段刻意收窄：给模型看的东西不需要面面俱到，
 * 少一个字段就少一条泄露路径。
 */
@Service
public class AgentInternalQueryServiceImpl implements AgentInternalQueryService {

    @Resource
    AccountMapper accountMapper;

    @Resource
    AccountProfileMapper accountProfileMapper;

    @Resource
    AgentTaskMapper agentTaskMapper;

    @Override
    public List<Map<String, Object>> findUsers(String keyword, int limit) {
        String kw = keyword == null ? "" : keyword.trim();
        if (kw.isEmpty()) {
            return List.of();
        }
        List<Account> accounts = accountMapper.selectList(Wrappers.<Account>lambdaQuery()
                .and(w -> w.like(Account::getUsername, kw).or().like(Account::getEmail, kw))
                .orderByAsc(Account::getId)
                .last("LIMIT " + clamp(limit)));
        List<Map<String, Object>> rows = new ArrayList<>(accounts.size());
        for (Account a : accounts) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", a.getId());
            row.put("username", a.getUsername());
            row.put("email", a.getEmail());
            row.put("role", a.getRole());
            rows.add(row);
        }
        return rows;
    }

    @Override
    public List<Map<String, Object>> findTasks(String status, int limit) {
        var query = Wrappers.<AgentTask>lambdaQuery();
        if (status != null && !status.isBlank()) {
            try {
                query.eq(AgentTask::getStatus, AgentTaskStatus.valueOf(status.trim().toUpperCase()));
            } catch (IllegalArgumentException e) {
                // 非法状态值不报错，按"不过滤"处理，工具调用不该因为写错枚举就 500
            }
        }
        query.orderByDesc(AgentTask::getId).last("LIMIT " + clamp(limit));
        List<AgentTask> tasks = agentTaskMapper.selectList(query);
        List<Map<String, Object>> rows = new ArrayList<>(tasks.size());
        for (AgentTask t : tasks) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", t.getId());
            row.put("userId", t.getUserId());
            row.put("status", t.getStatus() == null ? null : t.getStatus().name());
            row.put("result", snippet(t.getResult()));
            row.put("errorCode", t.getErrorCode());
            row.put("createdAt", t.getCreatedAt());
            rows.add(row);
        }
        return rows;
    }

    @Override
    public Map<String, Object> findAccountSnapshot(int uid) {
        Account account = accountMapper.selectById(uid);
        if (account == null) {
            return null;
        }
        AccountProfile profile = accountProfileMapper.selectById(uid);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", account.getId());
        row.put("username", account.getUsername());
        row.put("email", account.getEmail());
        row.put("role", account.getRole());
        row.put("registrationDate", account.getRegistrationDate());
        if (profile != null) {
            row.put("gender", profile.getGender());
            row.put("description", profile.getDescription());
            row.put("avatar", profile.getAvatar());
        }
        return row;
    }

    private static int clamp(int limit) {
        return Math.max(1, Math.min(limit, 20));
    }

    private static String snippet(String text) {
        if (text == null) {
            return null;
        }
        return text.length() <= 200 ? text : text.substring(0, 200) + "…";
    }
}
