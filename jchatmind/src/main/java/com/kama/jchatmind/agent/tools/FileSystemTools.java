package com.kama.jchatmind.agent.tools;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Slf4j
@Component
public class FileSystemTools implements Tool {

    private static final String BASE_DIRECTORY = System.getProperty("user.dir");

    @Override
    public String getName() {
        return "fileSystemTool";
    }

    @Override
    public String getDescription() {
        return "File system operations with post-operation validation.";
    }

    @Override
    public ToolType getType() {
        return ToolType.OPTIONAL;
    }

    @Override
    public String getFeedbackValidationStrategy() {
        return "Resolve paths inside the working directory and verify the filesystem state after each read/write/delete operation.";
    }

    @org.springframework.ai.tool.annotation.Tool(
            name = "readFile",
            description = "Read a file under the working directory."
    )
    public ToolResult<String> readFile(String filePath) {
        try {
            Path path = validateAndResolvePath(filePath);
            if (!Files.exists(path)) {
                return ToolResult.failure("File does not exist: " + filePath, true,
                        "Ask the user for an existing file path.");
            }
            if (!Files.isRegularFile(path)) {
                return ToolResult.failure("Path is not a regular file: " + filePath, true,
                        "Ask the user for a regular file path.");
            }
            String content = Files.readString(path);
            return validateFeedback(ToolResult.success(content, "File exists and content was read successfully."));
        } catch (Exception e) {
            log.error("Read file failed: {}", filePath, e);
            return ToolResult.failure("Read file failed: " + e.getMessage(), true,
                    "Check the file path and retry.");
        }
    }

    @org.springframework.ai.tool.annotation.Tool(
            name = "writeFile",
            description = "Write content to a file under the working directory."
    )
    public ToolResult<String> writeFile(String filePath, String content) {
        try {
            Path path = validateAndResolvePath(filePath);
            Path parent = path.getParent();
            if (parent != null && !Files.exists(parent)) {
                Files.createDirectories(parent);
            }
            Files.writeString(path, content, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
            if (!Files.exists(path) || !Files.readString(path).equals(content)) {
                return ToolResult.failure("Write verification failed: " + filePath, true,
                        "Retry writing the file and verify content after writing.");
            }
            return validateFeedback(ToolResult.success("File written: " + filePath,
                    "File exists and content matches the requested write."));
        } catch (Exception e) {
            log.error("Write file failed: {}", filePath, e);
            return ToolResult.failure("Write file failed: " + e.getMessage(), true,
                    "Check the path and write permission, then retry.");
        }
    }

    @org.springframework.ai.tool.annotation.Tool(
            name = "appendToFile",
            description = "Append content to a file under the working directory."
    )
    public ToolResult<String> appendToFile(String filePath, String content) {
        try {
            Path path = validateAndResolvePath(filePath);
            Path parent = path.getParent();
            if (parent != null && !Files.exists(parent)) {
                Files.createDirectories(parent);
            }
            Files.writeString(path, content, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            String current = Files.readString(path);
            if (!current.endsWith(content)) {
                return ToolResult.failure("Append verification failed: " + filePath, true,
                        "Retry appending and verify the target file content.");
            }
            return validateFeedback(ToolResult.success("Content appended: " + filePath,
                    "File exists and appended content is present."));
        } catch (Exception e) {
            log.error("Append file failed: {}", filePath, e);
            return ToolResult.failure("Append file failed: " + e.getMessage(), true,
                    "Check the path and write permission, then retry.");
        }
    }

    @org.springframework.ai.tool.annotation.Tool(
            name = "listFiles",
            description = "List files under a directory in the working directory."
    )
    public ToolResult<String> listFiles(String directoryPath) {
        try {
            Path path = directoryPath == null || directoryPath.isBlank()
                    ? Paths.get(BASE_DIRECTORY).toAbsolutePath().normalize()
                    : validateAndResolvePath(directoryPath);
            if (!Files.exists(path)) {
                return ToolResult.failure("Directory does not exist: " + directoryPath, true,
                        "Ask the user for an existing directory path.");
            }
            if (!Files.isDirectory(path)) {
                return ToolResult.failure("Path is not a directory: " + directoryPath, true,
                        "Ask the user for a directory path.");
            }
            try (Stream<Path> stream = Files.list(path)) {
                List<String> items = stream
                        .map(p -> Files.isDirectory(p) ? "[DIR] " + p.getFileName() : "[FILE] " + p.getFileName())
                        .sorted()
                        .collect(Collectors.toList());
                return validateFeedback(ToolResult.success(String.join("\n", items),
                        "Directory exists and listing completed."));
            }
        } catch (Exception e) {
            log.error("List files failed: {}", directoryPath, e);
            return ToolResult.failure("List files failed: " + e.getMessage(), true,
                    "Check the directory path and retry.");
        }
    }

    @org.springframework.ai.tool.annotation.Tool(
            name = "deleteFile",
            description = "Delete a file or directory under the working directory."
    )
    public ToolResult<String> deleteFile(String path) {
        try {
            Path filePath = validateAndResolvePath(path);
            if (!Files.exists(filePath)) {
                return ToolResult.failure("Path does not exist: " + path, true,
                        "Ask the user for an existing path.");
            }
            if (Files.isDirectory(filePath)) {
                try (Stream<Path> paths = Files.walk(filePath)) {
                    paths.sorted((a, b) -> b.compareTo(a)).forEach(this::deletePath);
                }
            } else {
                Files.delete(filePath);
            }
            if (Files.exists(filePath)) {
                return ToolResult.failure("Delete verification failed: " + path, true,
                        "Retry deletion or check file permissions.");
            }
            return validateFeedback(ToolResult.success("Deleted: " + path, "Path no longer exists after deletion."));
        } catch (Exception e) {
            log.error("Delete failed: {}", path, e);
            return ToolResult.failure("Delete failed: " + e.getMessage(), true,
                    "Check the path and permission, then retry.");
        }
    }

    @org.springframework.ai.tool.annotation.Tool(
            name = "createDirectory",
            description = "Create a directory under the working directory."
    )
    public ToolResult<String> createDirectory(String directoryPath) {
        try {
            Path path = validateAndResolvePath(directoryPath);
            Files.createDirectories(path);
            if (!Files.isDirectory(path)) {
                return ToolResult.failure("Directory verification failed: " + directoryPath, true,
                        "Retry creating the directory and verify the parent path.");
            }
            return validateFeedback(ToolResult.success("Directory ready: " + directoryPath,
                    "Directory exists after creation."));
        } catch (Exception e) {
            log.error("Create directory failed: {}", directoryPath, e);
            return ToolResult.failure("Create directory failed: " + e.getMessage(), true,
                    "Check the path and permission, then retry.");
        }
    }

    private void deletePath(Path path) {
        try {
            Files.delete(path);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private Path validateAndResolvePath(String filePath) {
        if (filePath == null || filePath.trim().isEmpty()) {
            throw new IllegalArgumentException("File path cannot be empty");
        }
        Path basePath = Paths.get(BASE_DIRECTORY).toAbsolutePath().normalize();
        Path resolvedPath = basePath.resolve(filePath).toAbsolutePath().normalize();
        if (!resolvedPath.startsWith(basePath)) {
            throw new SecurityException("Path traversal is not allowed: " + filePath);
        }
        return resolvedPath;
    }
}
