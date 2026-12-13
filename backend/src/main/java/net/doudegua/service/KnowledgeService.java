package net.doudegua.service;

import jakarta.annotation.Resource;
import net.doudegua.mapper.KnowledgeArticleMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Map;

/**
 * 知识库检索（演示版）：关键词 LIKE，返回标题/分类/摘要。
 * 客服 agent 回答政策类问题时先查这里，再把来源带进输出。
 */
@Service
public class KnowledgeService {

    @Resource
    KnowledgeArticleMapper knowledgeArticleMapper;

    public List<Map<String, Object>> search(String keyword, int limit) {
        if (!StringUtils.hasText(keyword)) {
            return List.of();
        }
        return knowledgeArticleMapper.search(keyword.trim(), Math.max(1, Math.min(limit, 10)));
    }
}
