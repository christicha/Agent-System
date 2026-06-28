package com.kama.jchatmind.config;

import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

@Component
public class ChatModelConfigLoader {

    private final ResourceLoader resourceLoader;
    private final YamlPropertySourceLoader yamlLoader = new YamlPropertySourceLoader();

    public ChatModelConfigLoader(ResourceLoader resourceLoader) {
        this.resourceLoader = resourceLoader;
    }

    public LoadedChatModelConfig loadFromApplicationYaml() {
        Resource resource = resolveApplicationYaml();
        try {
            List<PropertySource<?>> yamlSources = yamlLoader.load("runtime-chat-models", resource);
            MutablePropertySources propertySources = new MutablePropertySources();
            for (PropertySource<?> yamlSource : yamlSources) {
                propertySources.addLast(yamlSource);
            }
            Binder binder = new Binder(ConfigurationPropertySources.from(propertySources));
            ChatModelProperties properties = binder.bind("chat-models", ChatModelProperties.class)
                    .orElseGet(ChatModelProperties::new);
            return new LoadedChatModelConfig(properties, describe(resource));
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load chat model config from " + describe(resource), e);
        }
    }

    private Resource resolveApplicationYaml() {
        Path userDir = Path.of(System.getProperty("user.dir"));
        List<Path> sourceCandidates = new ArrayList<>();
        sourceCandidates.add(userDir.resolve("src/main/resources/application.yaml"));
        sourceCandidates.add(userDir.resolve("src/main/resources/application.yml"));
        sourceCandidates.add(userDir.resolve("jchatmind/src/main/resources/application.yaml"));
        sourceCandidates.add(userDir.resolve("jchatmind/src/main/resources/application.yml"));

        Path parentDir = userDir.getParent();
        if (parentDir != null) {
            sourceCandidates.add(parentDir.resolve("jchatmind/src/main/resources/application.yaml"));
            sourceCandidates.add(parentDir.resolve("jchatmind/src/main/resources/application.yml"));
        }

        for (Path candidate : sourceCandidates) {
            if (Files.isRegularFile(candidate)) {
                return new FileSystemResource(candidate);
            }
        }

        Resource classpathYaml = resourceLoader.getResource("classpath:application.yaml");
        if (classpathYaml.exists()) {
            return classpathYaml;
        }
        Resource classpathYml = resourceLoader.getResource("classpath:application.yml");
        if (classpathYml.exists()) {
            return classpathYml;
        }
        throw new IllegalStateException("application.yaml or application.yml not found");
    }

    private String describe(Resource resource) {
        try {
            return resource.getURI().toString();
        } catch (IOException ignored) {
            return resource.getDescription();
        }
    }

    public record LoadedChatModelConfig(ChatModelProperties properties, String source) {
    }
}
