package com.kama.jchatmind.service.strategy;

import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

@Component
public class KnowledgeDocumentImportStrategyFactory {

    private final Map<String, KnowledgeDocumentImportStrategy> registry = new HashMap<>();

    public KnowledgeDocumentImportStrategyFactory(List<KnowledgeDocumentImportStrategy> strategies) {
        for (KnowledgeDocumentImportStrategy strategy : strategies) {
            for (String fileType : strategy.supportedFileTypes()) {
                registry.put(normalize(fileType), strategy);
            }
        }
    }

    public Optional<KnowledgeDocumentImportStrategy> getStrategy(String fileType) {
        return Optional.ofNullable(registry.get(normalize(fileType)));
    }

    private String normalize(String fileType) {
        return fileType == null ? "" : fileType.toLowerCase(Locale.ROOT);
    }
}
