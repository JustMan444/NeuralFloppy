package com.justman444.neuralfloppy.engine;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.justman444.neuralfloppy.memory.verycold.DatabaseManager;
import com.justman444.neuralfloppy.tool.NeuralFloppyTool2_0_DT_snapchot2.Message;
import com.justman444.neuralfloppy.vector.VecEngine;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public class EmbeddingEngine {
    private static final URI OLLAMA_EMBED_URI = URI.create("http://localhost:11434/api/embeddings");
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final int MAX_TEXT_LENGTH = 500;
    private static final Gson GSON = new Gson();

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(TIMEOUT)
            .build();

    private final List<double[]> vectors = new ArrayList<>();
    private final List<String> texts = new ArrayList<>();
    private final List<Message> messages;

    public static String EMBED_MODEL = "nomic-embed-text";

    public EmbeddingEngine(List<Message> messages) {
        this.messages = messages;
    }

    public static String getFullEmbedModelName(String baseModel) {
        return baseModel + "-16k";
    }

    public int getEmbeddingDimension() {
        if (EMBED_MODEL.contains("mxbai") || EMBED_MODEL.contains("bge")) {
            return 1024;
        }
        return 768;
    }

    private String truncate(String content) {
        return content.length() > MAX_TEXT_LENGTH ? content.substring(0, MAX_TEXT_LENGTH) : content;
    }

    public void buildForColumn(String column) throws Exception {
        String fileName = "chat_" + column + ".ndjson";
        Path path = Path.of(fileName);
        if (!Files.exists(path)) {
            System.out.println("[EMBED] Файл колонки не найден: " + fileName);
            return;
        }

        List<Message> columnMessages = new ArrayList<>();
        try (Stream<String> lines = Files.lines(path, StandardCharsets.UTF_8)) {
            lines.forEach(line -> {
                if (line.isBlank()) return;
                try {
                    JsonObject obj = GSON.fromJson(line, JsonObject.class);
                    columnMessages.add(new Message(
                            obj.get("role").getAsString(),
                            obj.get("content").getAsString(),
                            obj.has("ts") ? obj.get("ts").getAsLong() : 0
                    ));
                } catch (Exception ignored) {
                }
            });
        }

        String tableName = "vec_items_" + column;
        boolean vecAvailable = VecEngine.isAvailable();
        if (vecAvailable) {
            VecEngine.rebuildTable(tableName, getEmbeddingDimension());
        }

        int i = 0;
        int skipped = 0;
        for (Message msg : columnMessages) {
            if (msg.content.isBlank()) continue;
            String text = truncate(msg.content);
            try {
                double[] vec = getEmbedding(text);
                if (vecAvailable) {
                    VecEngine.insert(tableName, i, vec);
                }
                i++;
            } catch (Exception e) {
                skipped++;
                System.err.println("[EMBED] Ошибка: " + e.getMessage());
            }
        }
        System.out.println("[EMBED] Построено " + i + " эмбеддингов для колонки '" + column + "'. Пропущено: " + skipped);
    }

    public List<double[]> getVectors() {
        return vectors;
    }

    public void build() throws Exception {
        vectors.clear();
        texts.clear();

        boolean vecAvailable = VecEngine.isAvailable();
        if (vecAvailable) {
            VecEngine.rebuildTable(getEmbeddingDimension());
        }

        int skipped = 0;
        int i = 0;
        for (Message msg : messages) {
            if (msg.content.isBlank()) continue;
            String text = truncate(msg.content);
            try {
                double[] vec = getEmbedding(text);
                vectors.add(vec);
                texts.add(text);

                if (vecAvailable) {
                    VecEngine.insert(i, vec);
                }
                i++;
            } catch (Exception e) {
                skipped++;
                System.err.println("[EMBED] Ошибка для фрагмента: " + e.getMessage());
            }
        }
        save();
        System.out.println("[EMBED] Построено " + vectors.size() + " эмбеддингов. Пропущено: " + skipped);
    }

    public double[] getEmbedding(String text) throws Exception {
        String payload = GSON.toJson(Map.of(
                "model", EMBED_MODEL,
                "prompt", text
        ));
        HttpRequest request = HttpRequest.newBuilder()
                .uri(OLLAMA_EMBED_URI)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                .timeout(TIMEOUT)
                .build();

        HttpResponse<String> resp = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        JsonObject json = GSON.fromJson(resp.body(), JsonObject.class);

        if (json.has("error")) {
            throw new RuntimeException("Embedding error: " + json.get("error").toString());
        }

        JsonArray embeddingArray = json.getAsJsonArray("embedding");
        if (embeddingArray == null) {
            throw new RuntimeException("No embedding in response");
        }

        double[] vec = new double[embeddingArray.size()];
        int i = 0;
        for (JsonElement e : embeddingArray) {
            vec[i++] = e.getAsDouble();
        }
        return vec;
    }

    public List<String> search(String query, int topN) throws Exception {
        if (vectors.isEmpty()) return List.of();
        double[] queryVec = getEmbedding(query);
        record Pair(int idx, double sim) {}
        List<Pair> scores = new ArrayList<>(vectors.size());
        for (int i = 0; i < vectors.size(); i++) {
            scores.add(new Pair(i, cosineSimilarity(queryVec, vectors.get(i))));
        }
        scores.sort((a, b) -> Double.compare(b.sim, a.sim));
        return scores.stream()
                .limit(topN)
                .map(p -> texts.get(p.idx))
                .collect(Collectors.toList());
    }

    public static double cosineSimilarity(double[] a, double[] b) {
        double dot = 0, normA = 0, normB = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
            normA += a[i] * a[i];
            normB += b[i] * b[i];
        }
        return dot / (Math.sqrt(normA) * Math.sqrt(normB));
    }

    public void save() throws Exception {
        DatabaseManager.clearEmbeddings();
        for (int i = 0; i < texts.size(); i++) {
            DatabaseManager.saveEmbedding(texts.get(i), vectors.get(i));
        }
    }

    public void load() throws Exception {
        vectors.clear();
        texts.clear();
        for (DatabaseManager.EmbeddingEntry entry : DatabaseManager.loadEmbeddings()) {
            vectors.add(entry.vec);
            texts.add(entry.content);
        }
    }
}
