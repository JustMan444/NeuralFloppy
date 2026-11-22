package com.justman444.neuralfloppy.command;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.justman444.neuralfloppy.tool.NeuralFloppyTool2_0_DT_snapchot2;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

//TODO: передать сюда ядро чтобы сделать buildForColumn и build() снова приватными (До этого сделать весь главный класс и проект не статическим)
public class EmbedCommandHandler {
    private static final Gson GSON = new Gson();

    public static void executeEmbed(String[] parts) {
        if (parts.length < 2) {
            System.out.println("Используй: :embed build|on|off|auto <N>|status");
            return;
        }
        switch (parts[1]) {
            case "build" -> {
                if (NeuralFloppyTool2_0_DT_snapchot2.isEmbedBuildInProgress()) {
                    System.out.println("Эмбеддинги уже строятся. Ожидайте.");
                    return;
                }
                String column = parts.length > 2 ? parts[2] : null;
                NeuralFloppyTool2_0_DT_snapchot2.setEmbedBuildInProgress(true);
                Thread bg = new Thread(() -> {
                    try {
                        if (column != null) {
                            System.out.println("[EMBED] Строю эмбеддинги для колонки '" + column + "'...");
                            NeuralFloppyTool2_0_DT_snapchot2.EmbeddingEngine.buildForColumn(column);
                        } else {
                            System.out.println("[EMBED] Строю эмбеддинги для глобальной памяти...");
                            NeuralFloppyTool2_0_DT_snapchot2.EmbeddingEngine.build();
                        }
                    } catch (Exception e) {
                        System.out.println("[EMBED] Ошибка: " + e.getMessage());
                    } finally {
                        NeuralFloppyTool2_0_DT_snapchot2.setEmbedBuildInProgress(false);
                    }
                });
                bg.setDaemon(true);
                bg.start();
                System.out.println("Эмбеддинги строятся в фоне.");
            }

            case "model" -> {
                if (parts.length < 3) {
                    System.out.println("Укажи модель. Например: :embed model nomic-embed-text");
                    System.out.println("Используй: :embed model <имя> [raw]");
                    System.out.println("  :embed model nomic-embed-text      - nomic-embed-text-16k");
                    System.out.println("  :embed model nomic-embed-text raw  - nomic-embed-text (без -16k)");
                    return;
                }
                String newModel = parts[2];
                boolean useRaw = parts.length > 3 && parts[3].equalsIgnoreCase("raw");
                if (!useRaw && !newModel.endsWith("-16k")) {
                    newModel = NeuralFloppyTool2_0_DT_snapchot2.EmbeddingEngine.getFullEmbedModelName(newModel);
                }
                boolean hasModel = false;
                try {
                    HttpClient client = HttpClient.newHttpClient();
                    HttpRequest req = HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:11434/api/tags"))
                            .timeout(Duration.ofSeconds(5))
                            .GET()
                            .build();
                    HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString());
                    JsonObject json = GSON.fromJson(resp.body(), JsonObject.class);
                    if (json.has("models")) {
                        JsonArray models = json.getAsJsonArray("models");
                        for (JsonElement m : models) {
                            String name = m.getAsJsonObject().get("name").getAsString();
                            if (name.startsWith(newModel)) {
                                hasModel = true;
                                break;
                            }
                        }
                    }
                } catch (Exception e) {
                    System.out.println("Не удалось проверить модель: " + e.getMessage());
                    return;
                }

                if (!hasModel) {
                    System.out.println("Модель " + newModel + " не скачана. Скачиваю...");
                    try {
                        ProcessBuilder pb = new ProcessBuilder("ollama", "pull", newModel);
                        pb.inheritIO();
                        Process p = pb.start();
                        p.waitFor();
                    } catch (Exception e) {
                        System.out.println("Ошибка скачивания: " + e.getMessage());
                        return;
                    }
                }

                NeuralFloppyTool2_0_DT_snapchot2.EmbeddingEngine.setEmbedModel(newModel);
                System.out.println("Эмбеддинг-модель сменена на " + newModel + ". Перестрой индекс: :embed build");
            }
            case "on" -> {
                NeuralFloppyTool2_0_DT_snapchot2.setEmbedEnabled(true);
                System.out.println("Эмбеддинги включены.");
            }
            case "off" -> {
                NeuralFloppyTool2_0_DT_snapchot2.setEmbedEnabled(false);
                System.out.println("Эмбеддинги выключены.");
            }
            case "auto" -> {
                if (parts.length < 3) {
                    System.out.println("Укажи число сообщений. Например: :embed auto 10");
                    return;
                }
                NeuralFloppyTool2_0_DT_snapchot2.setEmbedAutoThreshold(Integer.parseInt(parts[2]));
                NeuralFloppyTool2_0_DT_snapchot2.setEmbedNewCount(0);
                System.out.println("Авто-перестроение каждые " + NeuralFloppyTool2_0_DT_snapchot2.getEmbedAutoThreshold() + " новых сообщений.");
            }
            case "status" -> {
                System.out.println("Эмбеддинги: " + (NeuralFloppyTool2_0_DT_snapchot2.isEmbedEnabled() ? "вкл" : "выкл"));
                System.out.println("Векторов в памяти: " + NeuralFloppyTool2_0_DT_snapchot2.EmbeddingEngine.getVectors().size());
                System.out.println("Авто-перестроение: " + (NeuralFloppyTool2_0_DT_snapchot2.getEmbedAutoThreshold() > 0 ? "каждые " + NeuralFloppyTool2_0_DT_snapchot2.getEmbedAutoThreshold() + " сообщ." : "выкл"));
            }
            default -> System.out.println("Неизвестная подкоманда :embed");
        }
    }
}
