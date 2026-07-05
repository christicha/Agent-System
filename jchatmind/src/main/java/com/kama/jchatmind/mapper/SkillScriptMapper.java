package com.kama.jchatmind.mapper;

import com.kama.jchatmind.model.entity.SkillScript;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface SkillScriptMapper {
    int insert(SkillScript skillScript);

    List<SkillScript> selectBySkillIdsAndUserId(@Param("skillIds") List<String> skillIds,
                                                @Param("userId") String userId);

    List<SkillScript> selectBySkillIdAndUserId(@Param("skillId") String skillId,
                                               @Param("userId") String userId);

    int updateMetadataByIdAndUserId(@Param("id") String id,
                                    @Param("userId") String userId,
                                    @Param("metadata") String metadata);

    int deleteBySkillIdAndUserId(@Param("skillId") String skillId,
                                 @Param("userId") String userId);
}
