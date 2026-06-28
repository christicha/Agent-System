package com.kama.jchatmind.service;

import com.kama.jchatmind.model.response.CreateSkillResponse;
import com.kama.jchatmind.model.response.GetSkillsResponse;
import com.kama.jchatmind.model.entity.Skill;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

public interface SkillService {
    GetSkillsResponse getSkills();

    CreateSkillResponse uploadSkill(MultipartFile file);

    void deleteSkill(String skillId);

    List<Skill> findSkillsForAgent(List<String> skillIds, String userId);
}
