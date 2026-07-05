package com.kama.jchatmind.mapper;

import com.kama.jchatmind.model.entity.Agent;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * @author charon
 * @description 针对表【agent】的数据库操作Mapper
 * @createDate 2025-12-02 14:48:44
 * @Entity com.kama.jchatmind.model.entity.Agent
 */
@Mapper
public interface AgentMapper {
    int insert(Agent agent);

    Agent selectById(String id);

    Agent selectByIdAndUserId(@Param("id") String id, @Param("userId") String userId);

    List<Agent> selectAll();

    List<Agent> selectAllByUserId(@Param("userId") String userId);

    int deleteById(String id);

    int deleteByIdAndUserId(@Param("id") String id, @Param("userId") String userId);

    int removeSkillFromAgents(@Param("skillId") String skillId, @Param("userId") String userId);

    int updateById(Agent agent);

    int updateByIdAndUserId(@Param("agent") Agent agent, @Param("userId") String userId);
}
