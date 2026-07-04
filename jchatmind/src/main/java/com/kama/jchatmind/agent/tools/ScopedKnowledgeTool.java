package com.kama.jchatmind.agent.tools;

import com.kama.jchatmind.service.RagService;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class ScopedKnowledgeTool implements Tool {

    private final RagService ragService;
    private final Set<String> allowedKbIds;

    public ScopedKnowledgeTool(RagService ragService, List<String> allowedKbIds) {
        this.ragService = ragService;
        this.allowedKbIds = allowedKbIds == null ? Set.of() : new HashSet<>(allowedKbIds);
    }

    @Override
    public String getName() {
        return "KnowledgeTool";
    }

    @Override
    public String getDescription() {
        return "Search only the knowledge bases configured for the current agent.";
    }

    @Override
    public ToolType getType() {
        return ToolType.FIXED;
    }

    @Override
    public String getFeedbackValidationStrategy() {
        return "Verify that the knowledge base is allowed for this agent and return non-empty reranked RAG chunks.";
    }

    @org.springframework.ai.tool.annotation.Tool(
            name = "KnowledgeTool",
            description = "Search one of the current agent's allowed knowledge bases. Parameters: kbsId and query."
    )
    public ToolResult<String> knowledgeQuery(String kbsId, String query) {
        if (kbsId == null || kbsId.isBlank()) {
            return ToolResult.failure("Knowledge base id cannot be empty", true,
                    "Choose one of the allowed knowledge base ids from the agent context.");
        }
        if (query == null || query.isBlank()) {
            return ToolResult.failure("Query cannot be empty", true,
                    "Ask the user to provide a concrete search query.");
        }
        String effectiveKbId = resolveEffectiveKbId(kbsId);
        if (effectiveKbId == null) {
            return ToolResult.failure(
                    "Knowledge base is not allowed for this agent: " + kbsId,
                    true,
                    "Retry KnowledgeTool with one of these currently allowed knowledge base ids: " + allowedKbIds
            );
        }
        List<String> chunks = ragService.similaritySearch(effectiveKbId, query);
        if (chunks.isEmpty()) {
            return ToolResult.failure("No relevant knowledge chunks found", true,
                    "Try a more specific query or confirm the knowledge base contains relevant documents.");
        }
        return validateFeedback(ToolResult.success(
                String.join("\n", chunks),
                "RAG returned non-empty top chunks after hybrid retrieval and reranking."
        ));
    }

    private String resolveEffectiveKbId(String requestedKbId) {
        if (allowedKbIds.contains(requestedKbId)) {
            return requestedKbId;
        }
        if (allowedKbIds.size() == 1) {
            return allowedKbIds.iterator().next();
        }
        return null;
    }
}
