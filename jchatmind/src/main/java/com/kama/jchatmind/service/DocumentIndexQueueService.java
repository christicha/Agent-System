package com.kama.jchatmind.service;

public interface DocumentIndexQueueService {

    void enqueue(String kbId, String documentId, String fileType, String filePath);
}
