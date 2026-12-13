package net.doudegua.entity.dto;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.util.Date;

@Data
@TableName("db_knowledge_article")
public class KnowledgeArticle {

    @TableId(type = IdType.AUTO)
    Long id;

    String title;

    String category;

    String content;

    Date updatedAt;
}
