package com.kama.jchatmind.agent.tools;

import com.kama.jchatmind.service.RagService;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class KnowledgeTools implements Tool {

    private final RagService ragService;

    public KnowledgeTools(RagService ragService) {
        this.ragService = ragService;
    }

    @Override
    public String getName() {
        return "KnowledgeTool";
    }

    @Override
    public String getDescription() {
        return "Search the configured knowledge base and return relevant chunks.";
    }

    @Override
    public ToolType getType() {
        return ToolType.FIXED;
    }

    @Override
    public String getFeedbackValidationStrategy() {
        return "Verify that the knowledge base id and query are present, then require non-empty reranked RAG chunks.";
    }

    @org.springframework.ai.tool.annotation.Tool(
            name = "KnowledgeTool",
            description = "Search a knowledge base. Parameters: kbsId and query. Returns structured ToolResult."
    )
    public ToolResult<String> knowledgeQuery(String kbsId, String query) {
        if (kbsId == null || kbsId.isBlank()) {
            return ToolResult.failure("Knowledge base id cannot be empty", true,
                    "Ask the user which knowledge base should be searched.");
        }
        if (query == null || query.isBlank()) {
            return ToolResult.failure("Query cannot be empty", true,
                    "Ask the user to provide a concrete search query.");
        }
        List<String> chunks = ragService.similaritySearch(kbsId, query);
        if (chunks.isEmpty()) {
            return ToolResult.failure("No relevant knowledge chunks found", true,
                    "Try a more specific query or confirm the knowledge base contains relevant documents.");
        }
        return validateFeedback(ToolResult.success(
                String.join("\n", chunks),
                "RAG returned non-empty top chunks after hybrid retrieval and reranking."
        ));
    }
}
