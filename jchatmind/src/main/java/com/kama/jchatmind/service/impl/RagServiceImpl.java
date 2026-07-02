package com.kama.jchatmind.service.impl;

import com.kama.jchatmind.mapper.ChunkBgeM3Mapper;
import com.kama.jchatmind.model.entity.ChunkBgeM3;
import com.kama.jchatmind.service.BgeRerankerService;
import com.kama.jchatmind.service.LocalEmbeddingService;
import com.kama.jchatmind.service.RagService;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class RagServiceImpl implements RagService {
    private static final int FINAL_RESULT_LIMIT = 5;
    private static final int RECALL_LIMIT = 20;
    private static final int RRF_K = 60;

    private final ChunkBgeM3Mapper chunkBgeM3Mapper;
    private final BgeRerankerService bgeRerankerService;
    private final LocalEmbeddingService localEmbeddingService;

    public RagServiceImpl(
            ChunkBgeM3Mapper chunkBgeM3Mapper,
            BgeRerankerService bgeRerankerService,
            LocalEmbeddingService localEmbeddingService
    ) {
        this.chunkBgeM3Mapper = chunkBgeM3Mapper;
        this.bgeRerankerService = bgeRerankerService;
        this.localEmbeddingService = localEmbeddingService;
    }

    private float[] doEmbed(String text) {
        return localEmbeddingService.embed(text);
    }

    @Override
    public float[] embed(String text) {
        return doEmbed(text);
    }

    @Override
    public List<float[]> embedAll(List<String> texts) {
        return localEmbeddingService.embedAll(texts);
    }

    @Override
    public List<String> similaritySearch(String kbId, String title) {
        String queryEmbedding = toPgVector(doEmbed(title));
        List<ChunkBgeM3> vectorChunks = chunkBgeM3Mapper.vectorSearch(kbId, queryEmbedding, RECALL_LIMIT);
        List<ChunkBgeM3> bm25Chunks = chunkBgeM3Mapper.bm25Search(kbId, title, RECALL_LIMIT);
        List<ChunkBgeM3> filenameChunks = chunkBgeM3Mapper.filenameSearch(kbId, title, RECALL_LIMIT);

        List<ChunkBgeM3> rrfChunks = rrf(vectorChunks, bm25Chunks, filenameChunks);
        return bgeRerankerService.rerank(title, rrfChunks, FINAL_RESULT_LIMIT).stream()
                .map(ChunkBgeM3::getContent)
                .toList();
    }

    private List<ChunkBgeM3> rrf(List<ChunkBgeM3>... rankedLists) {
        Map<String, ChunkBgeM3> chunksById = new LinkedHashMap<>();
        Map<String, Double> scores = new HashMap<>();

        for (List<ChunkBgeM3> rankedChunks : rankedLists) {
            addRrfScores(rankedChunks, chunksById, scores);
        }

        List<ChunkBgeM3> result = new ArrayList<>(chunksById.values());
        result.sort((left, right) -> Double.compare(
                scores.getOrDefault(right.getId(), 0.0),
                scores.getOrDefault(left.getId(), 0.0)
        ));
        return result;
    }

    private void addRrfScores(
            List<ChunkBgeM3> rankedChunks,
            Map<String, ChunkBgeM3> chunksById,
            Map<String, Double> scores
    ) {
        for (int i = 0; i < rankedChunks.size(); i++) {
            ChunkBgeM3 chunk = rankedChunks.get(i);
            if (chunk.getId() == null) {
                continue;
            }
            chunksById.putIfAbsent(chunk.getId(), chunk);
            double score = 1.0 / (RRF_K + i + 1);
            scores.merge(chunk.getId(), score, Double::sum);
        }
    }

    private String toPgVector(float[] v) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < v.length; i++) {
            sb.append(v[i]);
            if (i < v.length - 1) {
                sb.append(",");
            }
        }
        sb.append("]");
        return sb.toString();
    }
}
