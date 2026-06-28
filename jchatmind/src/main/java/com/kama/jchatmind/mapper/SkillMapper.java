package com.kama.jchatmind.mapper;

import com.kama.jchatmind.model.entity.Skill;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface SkillMapper {
    int insert(Skill skill);

    Skill selectById(@Param("id") String id);

    Skill selectByIdAndUserId(@Param("id") String id, @Param("userId") String userId);

    List<Skill> selectAllByUserId(@Param("userId") String userId);

    List<Skill> selectByIdBatchAndUserId(@Param("ids") List<String> ids, @Param("userId") String userId);

    int deleteByIdAndUserId(@Param("id") String id, @Param("userId") String userId);
}
