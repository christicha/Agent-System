package com.kama.jchatmind.mapper;

import com.kama.jchatmind.model.entity.Document;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * @author charon
 * @description 针对表【document】的数据库操作Mapper
 * @createDate 2025-12-02 15:42:18
 * @Entity com.kama.jchatmind.model.entity.Document
 */
@Mapper
public interface DocumentMapper {
    int insert(Document document);

    Document selectById(String id);

    Document selectByIdAndUserId(@Param("id") String id, @Param("userId") String userId);

    List<Document> selectAll();

    List<Document> selectAllByUserId(@Param("userId") String userId);

    List<Document> selectByKbId(String kbId);

    List<Document> selectByKbIdAndUserId(@Param("kbId") String kbId, @Param("userId") String userId);

    int deleteById(String id);

    int deleteByIdAndUserId(@Param("id") String id, @Param("userId") String userId);

    int updateById(Document document);

    int updateByIdAndUserId(@Param("document") Document document, @Param("userId") String userId);

    int updateIndexStatus(
            @Param("id") String id,
            @Param("status") String status,
            @Param("progress") Integer progress,
            @Param("errorMessage") String errorMessage,
            @Param("processedAt") java.time.LocalDateTime processedAt
    );
}
