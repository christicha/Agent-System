package com.kama.jchatmind.service;

import com.kama.jchatmind.model.entity.Skill;
import com.kama.jchatmind.model.entity.SkillAsset;
import com.kama.jchatmind.model.entity.SkillScript;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.core.io.Resource;

import java.util.List;

public interface SkillScriptRuntimeService {
    List<SkillScript> findScriptsForSkills(List<Skill> skills);

    List<SkillAsset> findAssetsForSkills(List<Skill> skills);

    List<ToolCallback> buildToolCallbacks(List<Skill> activatedSkills);

    String describeSkillRuntime(List<SkillScript> scripts, List<SkillAsset> assets);

    Resource loadAsset(String assetId);

    SkillAsset getAsset(String assetId);

    Resource loadScriptOutput(String skillId, String runId, String filename);
}
