package com.kama.jchatmind.service.impl;

import com.kama.jchatmind.mapper.ChunkBgeM3Mapper;
import com.kama.jchatmind.mapper.DocumentMapper;
import com.kama.jchatmind.exception.BizException;
import com.kama.jchatmind.service.DocumentIndexQueueService;
import com.kama.jchatmind.service.strategy.KnowledgeDocumentImportStrategy;
import com.kama.jchatmind.service.strategy.KnowledgeDocumentImportStrategyFactory;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.RedisSystemException;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
@Slf4j
public class RedisStreamDocumentIndexQueueService implements DocumentIndexQueueService {

    private static final String STATUS_PENDING = "PENDING";
    private static final String STATUS_PARSING = "PARSING";
    private static final String STATUS_INDEXING = "INDEXING";
    private static final String STATUS_COMPLETED = "COMPLETED";
    private static final String STATUS_FAILED = "FAILED";

    private final StringRedisTemplate redisTemplate;
    private final DocumentMapper documentMapper;
    private final ChunkBgeM3Mapper chunkBgeM3Mapper;
    private final KnowledgeDocumentImportStrategyFactory importStrategyFactory;
    private volatile boolean streamAvailable = true;

    @Value("${document.index.stream-key:jchatmind:document:index:stream}")
    private String streamKey;

    @Value("${document.index.consumer-group:jchatmind-document-index-workers}")
    private String consumerGroup;

    @Value("${document.index.consumer-name:worker-1}")
    private String consumerName;

    @Value("${document.index.consume-count:3}")
    private int consumeCount;

    @Value("${document.index.block-ms:200}")
    private long blockMs;

    @Value("${document.index.max-retry-times:3}")
    private int maxRetryTimes;

    public RedisStreamDocumentIndexQueueService(
            StringRedisTemplate redisTemplate,
            DocumentMapper documentMapper,
            ChunkBgeM3Mapper chunkBgeM3Mapper,
            KnowledgeDocumentImportStrategyFactory importStrategyFactory
    ) {
        this.redisTemplate = redisTemplate;
        this.documentMapper = documentMapper;
        this.chunkBgeM3Mapper = chunkBgeM3Mapper;
        this.importStrategyFactory = importStrategyFactory;
    }

    @PostConstruct
    public void initConsumerGroup() {
        try {
            redisTemplate.opsForStream().add(StreamRecords.newRecord()
                    .in(streamKey)
                    .ofMap(Map.of("type", "init")));
            redisTemplate.opsForStream().createGroup(streamKey, ReadOffset.latest(), consumerGroup);
            log.info("Created Redis Stream consumer group: stream={}, group={}", streamKey, consumerGroup);
        } catch (RedisSystemException e) {
            if (containsMessage(e, "BUSYGROUP")) {
                log.info("Redis Stream consumer group already exists: stream={}, group={}", streamKey, consumerGroup);
                return;
            }
            if (isUnsupportedStreamCommand(e)) {
                streamAvailable = false;
                log.warn("Disable document index worker because Redis Stream commands are not supported. "
                        + "Please use Redis 5.0+ and enable XADD/XGROUP/XREADGROUP.", e);
                return;
            }
            log.warn("Failed to initialize document index Redis Stream group: stream={}, group={}, reason={}",
                    streamKey, consumerGroup, rootMessage(e), e);
        } catch (Exception e) {
            log.warn("Failed to initialize document index Redis Stream group: stream={}, group={}, reason={}",
                    streamKey, consumerGroup, rootMessage(e), e);
        }
    }

    @Override
    public void enqueue(String kbId, String documentId, String fileType, String filePath) {
        if (!streamAvailable) {
            throw new BizException("Redis Stream is not available. Please use Redis 5.0+ and enable XADD/XREADGROUP.");
        }
        Map<String, String> body = Map.of(
                "kbId", kbId,
                "documentId", documentId,
                "fileType", fileType == null ? "" : fileType,
                "filePath", filePath
        );
        redisTemplate.opsForStream().add(StreamRecords.newRecord()
                .in(streamKey)
                .ofMap(body));
        documentMapper.updateIndexStatus(documentId, STATUS_PENDING, 0, null, null);
        log.info("Document index task enqueued: documentId={}, fileType={}", documentId, fileType);
    }

    @Scheduled(fixedDelayString = "${document.index.consume-delay-ms:1000}")
    public void consume() {
        if (!streamAvailable) {
            return;
        }
        try {
            process(StreamOffset.create(streamKey, ReadOffset.from("0")));
            process(StreamOffset.create(streamKey, ReadOffset.lastConsumed()));
        } catch (RedisSystemException e) {
            if (isUnsupportedStreamCommand(e)) {
                streamAvailable = false;
                log.warn("Disable document index worker because Redis Stream commands are not supported. "
                        + "Please use Redis 5.0+ and enable XREADGROUP.");
                return;
            }
            log.warn("Document index worker skipped this round because Redis is unavailable: {}", rootMessage(e));
        } catch (Exception e) {
            log.warn("Document index worker skipped this round: {}", e.getMessage(), e);
        }
    }

    private void process(StreamOffset<String> offset) {
        List<MapRecord<String, Object, Object>> records = redisTemplate.opsForStream().read(
                Consumer.from(consumerGroup, consumerName),
                StreamReadOptions.empty()
                        .count(Math.max(consumeCount, 1))
                        .block(Duration.ofMillis(Math.max(blockMs, 1))),
                offset
        );
        if (records == null || records.isEmpty()) {
            return;
        }
        for (MapRecord<String, Object, Object> record : records) {
            processRecord(record);
        }
    }

    private void processRecord(MapRecord<String, Object, Object> record) {
        String documentId = value(record, "documentId");
        if (!StringUtils.hasText(documentId)) {
            ack(record.getId());
            return;
        }

        try {
            String kbId = value(record, "kbId");
            String fileType = value(record, "fileType");
            String filePath = value(record, "filePath");
            if (!StringUtils.hasText(kbId) || !StringUtils.hasText(filePath)) {
                throw new IllegalArgumentException("Invalid document index task payload");
            }
            if (documentMapper.selectById(documentId) == null) {
                redisTemplate.delete(retryKey(documentId));
                ack(record.getId());
                log.warn("Discard orphan document index task because document does not exist: documentId={}", documentId);
                return;
            }

            Optional<KnowledgeDocumentImportStrategy> strategy = importStrategyFactory.getStrategy(fileType);
            if (strategy.isEmpty()) {
                throw new IllegalArgumentException("No knowledge import strategy found for file type: " + fileType);
            }

            documentMapper.updateIndexStatus(documentId, STATUS_PARSING, 10, null, null);
            chunkBgeM3Mapper.deleteByDocId(documentId);
            documentMapper.updateIndexStatus(documentId, STATUS_INDEXING, 40, null, null);
            strategy.get().importDocument(kbId, documentId, filePath);
            documentMapper.updateIndexStatus(documentId, STATUS_COMPLETED, 100, null, LocalDateTime.now());
            redisTemplate.delete(retryKey(documentId));
            ack(record.getId());
            log.info("Document index task completed: documentId={}", documentId);
        } catch (Exception e) {
            handleFailure(record, documentId, e);
        }
    }

    private void handleFailure(MapRecord<String, Object, Object> record, String documentId, Exception e) {
        Long retryTimes = redisTemplate.opsForValue().increment(retryKey(documentId));
        long currentRetryTimes = retryTimes == null ? 1 : retryTimes;
        if (currentRetryTimes >= Math.max(maxRetryTimes, 1)) {
            documentMapper.updateIndexStatus(
                    documentId,
                    STATUS_FAILED,
                    0,
                    abbreviate(e.getMessage()),
                    LocalDateTime.now()
            );
            ack(record.getId());
            log.error("Document index task failed permanently: documentId={}, retryTimes={}",
                    documentId, currentRetryTimes, e);
            return;
        }

        documentMapper.updateIndexStatus(
                documentId,
                STATUS_PENDING,
                0,
                "Retry " + currentRetryTimes + "/" + maxRetryTimes + ": " + abbreviate(e.getMessage()),
                null
        );
        log.warn("Document index task failed and will be retried: documentId={}, retryTimes={}",
                documentId, currentRetryTimes, e);
    }

    private void ack(RecordId recordId) {
        redisTemplate.opsForStream().acknowledge(streamKey, consumerGroup, recordId);
    }

    private String value(MapRecord<String, Object, Object> record, String key) {
        Object value = record.getValue().get(key);
        return value == null ? null : String.valueOf(value);
    }

    private String retryKey(String documentId) {
        return "jchatmind:document:index:retry:" + documentId;
    }

    private String abbreviate(String message) {
        if (message == null || message.isBlank()) {
            return "Document index failed";
        }
        return message.length() <= 500 ? message : message.substring(0, 500);
    }

    private boolean isUnsupportedStreamCommand(Exception e) {
        Throwable current = e;
        while (current != null) {
            String message = current.getMessage();
            if (message != null) {
                String lower = message.toLowerCase();
                if (lower.contains("unknown command")
                        && (lower.contains("xreadgroup") || lower.contains("xadd") || lower.contains("xgroup"))) {
                    return true;
                }
            }
            current = current.getCause();
        }
        return false;
    }

    private boolean containsMessage(Throwable throwable, String keyword) {
        Throwable current = throwable;
        while (current != null) {
            String message = current.getMessage();
            if (message != null && message.contains(keyword)) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        Throwable root = throwable;
        while (current != null) {
            root = current;
            current = current.getCause();
        }
        String message = root == null ? null : root.getMessage();
        return StringUtils.hasText(message) ? message : throwable.getClass().getSimpleName();
    }
}
