package com.kama.jchatmind.model.dto;

import lombok.Builder;
import lombok.Data;

import java.util.List;

@Data
@Builder
public class SkillScriptExecutionResult {
    /**
     * DIRECT_OUTPUT means the model should answer from stdout directly.
     * DOWNLOAD_OUTPUT means generated files are available and should be surfaced to the user.
     */
    private String outputMode;

    private Boolean hasDownloads;

    private String modelInstruction;

    private String stdout;
    private String stderr;
    private Integer exitCode;
    private List<DownloadFile> downloads;

    @Data
    @Builder
    public static class DownloadFile {
        private String filename;
        private String artifactId;
        private String relativePath;
        private String downloadUrl;
        private Long size;
    }
}
