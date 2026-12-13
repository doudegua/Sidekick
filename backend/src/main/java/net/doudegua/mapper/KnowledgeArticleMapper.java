package net.doudegua.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import net.doudegua.entity.dto.KnowledgeArticle;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

@Mapper
public interface KnowledgeArticleMapper extends BaseMapper<KnowledgeArticle> {

    /**
     * 演示用的关键词检索：标题/内容 LIKE，截取前 200 字作为摘要。
     * 生产可以换全文索引或向量检索，接口形状保持不变。
     */
    @Select("""
            SELECT id, title, category, LEFT(content, 200) AS snippet, updated_at AS updatedAt
            FROM db_knowledge_article
            WHERE title LIKE CONCAT('%', #{keyword}, '%')
               OR content LIKE CONCAT('%', #{keyword}, '%')
            ORDER BY updated_at DESC
            LIMIT #{limit}
            """)
    List<Map<String, Object>> search(@Param("keyword") String keyword, @Param("limit") int limit);
}
