package com.kama.jchatmind.controller;

import com.kama.jchatmind.model.response.CreateSkillResponse;
import com.kama.jchatmind.model.response.GetSkillsResponse;
import com.kama.jchatmind.model.common.ApiResponse;
import com.kama.jchatmind.service.SkillService;
import lombok.AllArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api")
@AllArgsConstructor
public class SkillController {
    private final SkillService skillService;

    @GetMapping("/skills")
    public ApiResponse<GetSkillsResponse> getSkills() {
        return ApiResponse.success(skillService.getSkills());
    }

    @PostMapping("/skills/upload")
    public ApiResponse<CreateSkillResponse> uploadSkill(@RequestParam("file") MultipartFile file) {
        return ApiResponse.success(skillService.uploadSkill(file));
    }

    @DeleteMapping("/skills/{skillId}")
    public ApiResponse<Void> deleteSkill(@PathVariable String skillId) {
        skillService.deleteSkill(skillId);
        return ApiResponse.success();
    }
}
