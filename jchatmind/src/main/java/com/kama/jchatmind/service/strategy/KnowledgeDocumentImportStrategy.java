package com.kama.jchatmind.service.strategy;

/**
 * Strategy for importing a stored document into the knowledge-base vector table.
 */
public interface KnowledgeDocumentImportStrategy {

    /**
     * File extensions supported by this strategy, without leading dots.
     */
    String[] supportedFileTypes();

    /**
     * Parse the stored file and create vector chunks for the knowledge base.
     */
    void importDocument(String kbId, String documentId, String filePath);
}
