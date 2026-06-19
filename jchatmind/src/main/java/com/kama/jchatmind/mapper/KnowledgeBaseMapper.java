package com.kama.jchatmind.mapper;

import com.kama.jchatmind.model.entity.KnowledgeBase;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
* @author charon
* @description 针对表【knowledge_base】的数据库操作Mapper
* @createDate 2025-12-02 15:42:24
* @Entity com.kama.jchatmind.model.entity.KnowledgeBase
*/
@Mapper
public interface KnowledgeBaseMapper {
    int insert(KnowledgeBase knowledgeBase);

    KnowledgeBase selectById(String id);

    KnowledgeBase selectByIdAndUserId(@Param("id") String id, @Param("userId") String userId);

    List<KnowledgeBase> selectAll();

    List<KnowledgeBase> selectAllByUserId(@Param("userId") String userId);

    List<KnowledgeBase> selectByIdBatch(@Param("ids") List<String> ids);

    List<KnowledgeBase> selectByIdBatchAndUserId(@Param("ids") List<String> ids, @Param("userId") String userId);

    int deleteById(String id);

    int deleteByIdAndUserId(@Param("id") String id, @Param("userId") String userId);

    int updateById(KnowledgeBase knowledgeBase);

    int updateByIdAndUserId(@Param("knowledgeBase") KnowledgeBase knowledgeBase, @Param("userId") String userId);
}
