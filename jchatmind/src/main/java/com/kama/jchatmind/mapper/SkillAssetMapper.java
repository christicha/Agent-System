package com.kama.jchatmind.mapper;

import com.kama.jchatmind.model.entity.SkillAsset;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

@Mapper
public interface SkillAssetMapper {
    int insert(SkillAsset skillAsset);

    SkillAsset selectByIdAndUserId(@Param("id") String id, @Param("userId") String userId);

    List<SkillAsset> selectBySkillIdsAndUserId(@Param("skillIds") List<String> skillIds,
                                               @Param("userId") String userId);

    List<SkillAsset> selectBySkillIdAndUserId(@Param("skillId") String skillId,
                                              @Param("userId") String userId);

    int deleteBySkillIdAndUserId(@Param("skillId") String skillId,
                                 @Param("userId") String userId);
}
