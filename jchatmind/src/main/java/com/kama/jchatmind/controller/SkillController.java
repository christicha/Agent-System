package com.kama.jchatmind.controller;

import com.kama.jchatmind.model.response.CreateSkillResponse;
import com.kama.jchatmind.model.response.GetSkillsResponse;
import com.kama.jchatmind.model.common.ApiResponse;
import com.kama.jchatmind.model.entity.SkillAsset;
import com.kama.jchatmind.exception.BizException;
import com.kama.jchatmind.service.SkillService;
import com.kama.jchatmind.service.SkillScriptRuntimeService;
import lombok.AllArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;

@RestController
@RequestMapping("/api")
@AllArgsConstructor
public class SkillController {
    private final SkillService skillService;
    private final SkillScriptRuntimeService skillScriptRuntimeService;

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

    @GetMapping("/skills/assets/{assetId}/download")
    public ResponseEntity<Resource> downloadAsset(@PathVariable String assetId) {
        SkillAsset asset = skillScriptRuntimeService.getAsset(assetId);
        Resource resource = skillScriptRuntimeService.loadAsset(assetId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + asset.getFilename() + "\"")
                .header(HttpHeaders.CONTENT_TYPE, asset.getContentType())
                .body(resource);
    }

    @GetMapping("/skills/{skillId}/script-runs/{runId}/files/{filename:.+}")
    public ResponseEntity<Resource> downloadScriptOutput(@PathVariable String skillId,
                                                         @PathVariable String runId,
                                                         @PathVariable String filename) {
        return scriptOutputResponse(skillId, runId, filename);
    }

    @GetMapping("/skills/{skillId}/script-runs/{runId}/download")
    public ResponseEntity<Resource> downloadScriptOutputByPath(@PathVariable String skillId,
                                                               @PathVariable String runId,
                                                               @RequestParam("path") String path) {
        return scriptOutputResponse(skillId, runId, path);
    }

    private ResponseEntity<Resource> scriptOutputResponse(String skillId, String runId, String path) {
        Resource resource;
        try {
            resource = skillScriptRuntimeService.loadScriptOutput(skillId, runId, path);
        } catch (BizException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage(), e);
        }
        String filename = path.contains("/") ? path.substring(path.lastIndexOf('/') + 1) : path;
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(filename, StandardCharsets.UTF_8)
                        .build()
                        .toString())
                .body(resource);
    }
}
