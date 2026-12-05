package com.justman444.neuralfloppy.tool;

import com.justman444.neuralfloppy.command.HelpCommandHandler;
import com.justman444.neuralfloppy.command.MiniToolsCommandHandler;
import com.justman444.neuralfloppy.command.TestCommandHandler;
import com.justman444.neuralfloppy.command.VisualCommandHandler;
import com.justman444.neuralfloppy.engine.AskEngine;
import com.justman444.neuralfloppy.config.ConfigManager;
import com.justman444.neuralfloppy.engine.EmbeddingEngine;
import com.justman444.neuralfloppy.entity.records.Episode;
import com.justman444.neuralfloppy.memory.api.ColumnMemory;
import com.justman444.neuralfloppy.memory.cold.MemoryManager;
import com.justman444.neuralfloppy.memory.hot.HotMemoryManager;
import com.justman444.neuralfloppy.memory.verycold.DatabaseManager;
import com.justman444.neuralfloppy.module.ModuleContext;
import com.justman444.neuralfloppy.module.ModuleLoader;
import com.justman444.neuralfloppy.vector.VecEngine;
import com.justman444.neuralfloppy.vector.VecMatch;
import com.justman444.neuralfloppy.module.Module;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.*;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.net.URLEncoder;

public class NeuralFloppyTool2_0_DT_snapchot2 implements NeuralFloppyCore {
    private  final String PERSONA_FILE = "persona.txt";
    private  final String NDJSON_FILE = "chat.ndjson";
    private  final String ARCHIVE_DIR = "archive";
    private  String API_KEY = "sk-or-v1-....."; // API ключ
    private  double temperature = 0.7;
    private  int maxTokens = 500;
    private  final String OLLAMA_URL = "http://localhost:11434/api/generate";
    private  final Gson GSON = new Gson();
    private  BufferedReader reader;

    public List<Message> messages = new ArrayList<>();
    private  Map<String, List<Integer>> wordIndex = new HashMap<>();
    private  String currentPersona = "";

    private NeuralFloppyCore coreInstance;

    public enum Mode { API, LOCAL, MANUAL }
    private  Mode currentMode = Mode.API;
    private  String currentModel = "openrouter/free";
    private  boolean autoSave = true;
    private  boolean streaming = true;
    // Режимы NeuralFloppy 1.9.2
    private  boolean gameModeEnabled = false;    // Активация игрового API
    private  String defaultColumn = null;        // Колонка памяти по умолчанию
    private  boolean silentMode = false;         // Режим без генерации ответа
    private  boolean compressEnabled = true;     // Автосжатие в долгую память
    private  boolean dynamicContext = true;      // Динамический контекст

    private  int contextSize = 10; // по умолчанию
    private  boolean thinkingEnabled = false;
    private  boolean webSearchEnabled = false;

    // Эмбеддинги
    private  boolean embedEnabled = false;
    private  int embedAutoThreshold = 0; // 0 = выключено
    private  int embedNewCount = 0;
    private  boolean embedBuildInProgress = false;

    private  int personaAutoThreshold = 0; // 0 = выключено
    private  int personaNewCount = 0;

    private  int memoryAutoThreshold = 0;
    private  int memoryNewCount = 0;


    private  ModuleContext moduleContext;

    private  int numCtx = 32768;

    private  int warm_tokens = 32000;

    private  String searchEngine = "classic"; // classic | vec | hybrid | manual

    private EmbeddingEngine embeddingEngine = new EmbeddingEngine(messages);

    private final StorageManager storageManager = new StorageManager();
    void ensureEmbeddingModel() throws IOException, InterruptedException {
        String model = EmbeddingEngine.EMBED_MODEL;
        // Проверяем, есть ли модель в Ollama
        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:11434/api/tags"))
                .GET()
                .build();
        HttpResponse<String> resp = client.send(request, HttpResponse.BodyHandlers.ofString());
        JsonObject json = GSON.fromJson(resp.body(), JsonObject.class);
        boolean hasModel = false;
        if (json.has("models")) {
            JsonArray models = json.getAsJsonArray("models");
            for (JsonElement m : models) {
                String name = m.getAsJsonObject().get("name").getAsString();
                if (name.startsWith(model)) {
                    hasModel = true;
                    break;
                }
            }
        }
        if (!hasModel) {
            System.out.println("[OLLAMA] Модель " + model + " не найдена. Скачиваю...");
            ProcessBuilder pb = new ProcessBuilder("ollama", "pull", model);
            pb.inheritIO();
            Process p = pb.start();
            p.waitFor();
        }
    }
    public List<Message> loadMessagesFromDb() throws SQLException {
        List<Message> list = new ArrayList<>();
        String sql = "SELECT role, content, ts FROM messages ORDER BY id";
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:neuralfloppy.db");
             Statement stmt = c.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                list.add(new Message(rs.getString("role"), rs.getString("content"), rs.getLong("ts")));
            }
        }
        return list;
    }
    void ensureDirectoriesAndFiles() throws IOException {
        // Создаём все нужные папки
        Files.createDirectories(Path.of("data"));
        Files.createDirectories(Path.of("archive"));
        Files.createDirectories(Path.of("personas"));
        Files.createDirectories(Path.of("themes"));
        Files.createDirectories(Path.of("presets"));
        Files.createDirectories(Path.of("out"));

        // Создаём пустой chat.ndjson, если его нет
        Path ndjsonPath = Path.of("chat.ndjson");
        if (!Files.exists(ndjsonPath)) {
            Files.createFile(ndjsonPath);
        }

        // Создаём пустой persona.txt, если его нет
        Path personaPath = Path.of("persona.txt");
        if (!Files.exists(personaPath)) {
            Files.writeString(personaPath, "[СИСТЕМА]\nТы — ИИ-наставник внутри NeuralFloppy.\n");
        }

        // Создаём пустые файлы тем и пресетов, если их нет (можно заменить на создание пустых JSON)
        // Пресеты уже создаются через команды, но на всякий случай создадим папку
    }

    String askLocal(String question, String column) throws Exception {
        if (column == null) return askLocal(question);

        ensureOllamaRunning();
        String persona = currentPersona;
        List<String> ctx = searchContext(question, contextSize, column);
        String context = String.join("\n---\n", ctx);
        String prompt = String.format("""
        %s

        Вот история твоего общения с учеником:
        %s

        Ученик спросил: %s
        Ответь как тот самый наставник:""", persona, context, question);

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:11434/api/generate"))
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(Map.of(
                        "model", currentModel,
                        "prompt", prompt,
                        "stream", false,
                        "options", Map.of("num_ctx", 32768),
                        "temperature", temperature
                )), StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        String body = response.body();
        JsonObject json = GSON.fromJson(body, JsonObject.class);
        if (json.has("response")) {
            JsonElement resp = json.get("response");
            if (resp != null && !resp.isJsonNull()) return resp.getAsString();
            return "Локальная модель вернула пустой ответ.";
        }
        return "Ошибка Ollama: " + body;
    }
    String askAPI(String question, String column) throws Exception {
        if (column == null) return askAPI(question);

        String persona = currentPersona;
        List<String> ctx = searchContext(question, contextSize, column);
        String context = String.join("\n---\n", ctx);
        String prompt = String.format("""
        %s

        Вот история твоего общения с учеником:
        %s

        Ученик спросил: %s
        Ответь как тот самый наставник:""", persona, context, question);

        // Дальше — тот же код запроса к API, что и в askAPI(question).
        // Чтобы не дублировать, просто временно выставим контекст через флаг.
        // Но проще всего — скопировать блок ниже (это честнее, чем плодить хаки).
        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://openrouter.ai/api/v1/chat/completions"))
                .header("Authorization", "Bearer " + API_KEY)
                .header("HTTP-Referer", "http://localhost")
                .header("X-Title", "NeuralFloppy")
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(Map.of(
                        "model", currentModel,
                        "messages", List.of(Map.of("role", "user", "content", prompt)),
                        "temperature", temperature,
                        "max_tokens", 500
                )), StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        String body = response.body();
        JsonObject json = GSON.fromJson(body, JsonObject.class);
        if (json.has("choices") && json.getAsJsonArray("choices").size() > 0) {
            JsonObject message = json.getAsJsonArray("choices").get(0)
                    .getAsJsonObject().getAsJsonObject("message");
            JsonElement content = message.get("content");
            if (content != null && !content.isJsonNull()) return content.getAsString();
            return "Модель не ответила.";
        }
        return "Ошибка API: " + body;
    }
    String askApibutAskEngine(String question,AskEngine.Mode mode) {
        AskEngine.AskRequest request = new AskEngine.AskRequest();
        request.mode = mode;
        request.question = question;
        AskEngine.AskResponse response = null;
        try {
            response = AskEngine.ask(request);
        } catch (Exception e) {

        }
        return response.answer;
    }
    // ================== API ==================
    String askAPI(String question) throws Exception {

        String prefix = HotMemoryManager.getPrefix();  // ← стабильный префикс
        List<String> ctx = searchContext(question, contextSize);
        String context = String.join("\n---\n", ctx);

        String prompt = String.format("""
            %s

            Ученик спросил: %s

            Вот история твоего общения с учеником (используй для контекста):
            %s

            Ответь как тот самый наставник:""", prefix, question, context);

        if (webSearchEnabled) {

            if (ctx.isEmpty() || ctx.size() < 3) {
                System.out.println("[Авто-поиск] Ищу в интернете: " + question);
                try {
                    String webResult = WebSearchEngine.search(question);
                    if (!webResult.isBlank()) {
                        context += "\n[Из интернета]: " + webResult;
                    }
                } catch (Exception e) { /* игнорируем */ }
            }
        }


        if (thinkingEnabled) {
            prompt = "Думай шаг за шагом и рассуждай вслух перед ответом.\n" + prompt;
        }

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://openrouter.ai/api/v1/chat/completions"))
                .header("Authorization", "Bearer " + API_KEY)
                .header("HTTP-Referer", "http://localhost")
                .header("X-Title", "NeuralFloppy")
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(Map.of(
                        "model", currentModel,
                        "messages", List.of(Map.of("role", "user", "content", prompt)),
                        "temperature", temperature,
                        "max_tokens", maxTokens
                )), StandardCharsets.UTF_8))
                .build();


        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        String body = response.body();
        JsonObject json = GSON.fromJson(body, JsonObject.class);
        if (body.contains("exceed_context_size") && contextSize > 50) {
            contextSize -= 50;
            System.out.println("[UAZ] Уменьшаю контекст до " + contextSize);
            return askAPI(question);
        }

        if (json.has("choices") && json.getAsJsonArray("choices").size() > 0) {
            JsonObject message = json.getAsJsonArray("choices").get(0)
                    .getAsJsonObject().getAsJsonObject("message");
            JsonElement content = message.get("content");
            if (content != null && !content.isJsonNull()) {
                if (json.has("usage")) {
                    JsonObject usage = json.getAsJsonObject("usage");
                    long hit = usage.has("prompt_cache_hit_tokens")
                            ? usage.get("prompt_cache_hit_tokens").getAsLong() : 0;
                    long miss = usage.has("prompt_cache_miss_tokens")
                            ? usage.get("prompt_cache_miss_tokens").getAsLong() : 0;
                    long completion = usage.has("completion_tokens")
                            ? usage.get("completion_tokens").getAsLong() : 0;
                    long promptTotal = usage.has("prompt_tokens")
                            ? usage.get("prompt_tokens").getAsLong() : 0;

                    System.out.println("[CACHE] hit=" + hit + " miss=" + miss +
                            " (prompt=" + promptTotal + ") completion=" + completion);
                }
                return content.getAsString();
            } else {
                return "Модель не ответила. Возможно, сработал фильтр безопасности. Попробуй другую модель.";
            }
        }

        return "Ошибка API: " + body;
    }
    public boolean ensureOllamaInstalled() {
        // Проверяем, есть ли ollama в PATH
        try {
            ProcessBuilder pb = new ProcessBuilder("ollama", "--version");
            pb.redirectErrorStream(true);
            Process p = pb.start();
            BufferedReader reader = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String line;
            while ((line = reader.readLine()) != null) {
                System.out.println("[OLLAMA] " + line);
                return true;
            }
        } catch (IOException e) {
            System.out.println("[OLLAMA] Ollama не найдена в PATH!");
            System.out.println("[OLLAMA] Пожалуйста, установите её с https://ollama.com/download");
            System.out.println("[OLLAMA] После установки перезапустите NeuralFloppy.");
            return false;
        }
        return false;
    }

    String askAPIStreaming(String question) throws Exception {
        String persona = currentPersona;
        List<String> ctx = searchContext(question, contextSize);
        String context = String.join("\n---\n", ctx);
        if (webSearchEnabled) {
            if (ctx.isEmpty() || ctx.size() < 3) {
                System.out.println("[Авто-поиск] Ищу в интернете: " + question);
                try {
                    String webResult = WebSearchEngine.search(question);
                    if (!webResult.isBlank()) {
                        context += "\n[Из интернета]: " + webResult;
                    }
                } catch (Exception e) { /* игнорируем */ }
            }
        }
        String prompt = String.format("""
            %s

            Вот история твоего общения с учеником:
            %s

            Ученик спросил: %s
            Ответь как тот самый наставник:""", persona, context, question);

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://openrouter.ai/api/v1/chat/completions"))
                .header("Authorization", "Bearer " + API_KEY)
                .header("HTTP-Referer", "http://localhost")
                .header("X-Title", "NeuralFloppy")
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(Map.of(
                        "model", currentModel,
                        "messages", List.of(Map.of("role", "user", "content", prompt)),
                        "temperature", temperature,
                        "max_tokens", maxTokens,
                        "stream", true
                )), StandardCharsets.UTF_8))
                .build();

        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        BufferedReader in = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8));
        StringBuilder fullAnswer = new StringBuilder();
        String line;
        while ((line = in.readLine()) != null) {
            if (line.startsWith("data: ")) {
                String jsonStr = line.substring(6).trim();
                if (jsonStr.equals("[DONE]")) continue;
                try {
                    JsonObject json = GSON.fromJson(jsonStr, JsonObject.class);
                    if (json.has("choices") && json.getAsJsonArray("choices").size() > 0) {
                        JsonObject delta = json.getAsJsonArray("choices").get(0).getAsJsonObject();
                        String chunk = null;
                        if (delta.has("delta") && delta.getAsJsonObject("delta").has("content")) {
                            chunk = delta.getAsJsonObject("delta").get("content").getAsString();
                        } else if (delta.has("message") && delta.getAsJsonObject("message").has("content")) {
                            chunk = delta.getAsJsonObject("message").get("content").getAsString();
                        }
                        if (chunk != null) {
                            System.out.print(chunk);
                            fullAnswer.append(chunk);
                        }
                    }
                } catch (Exception e) {}
            }
        }
        System.out.println();
        return fullAnswer.toString();
    }

    // ================== LOCAL ==================
    String askLocal(String question) throws Exception {
        ensureOllamaRunning();
        String persona = currentPersona;
        List<String> ctx = searchContext(question, contextSize);
        String context = String.join("\n---\n", ctx);
        if (webSearchEnabled) {
            if (ctx.isEmpty() || ctx.size() < 3) {
                System.out.println("[Авто-поиск] Ищу в интернете: " + question);
                try {
                    String webResult = WebSearchEngine.search(question);
                    if (!webResult.isBlank()) {
                        context += "\n[Из интернета]: " + webResult;
                    }
                } catch (Exception e) { /* игнорируем */ }
            }
        }
        String prompt = String.format("""
            %s

            Вот история твоего общения с учеником:
            %s

            Ученик спросил: %s
            Ответь как тот самый наставник:""", persona, context, question);

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:11434/api/generate"))
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(Map.of(
                        "model", currentModel,
                        "prompt", prompt,
                        "stream", false,
                        "options", Map.of("num_ctx", 32768, "num_predict", 2048, "temperature", temperature)
                )), StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        String body = response.body();
        JsonObject json = GSON.fromJson(body, JsonObject.class);
        if (body.contains("exceed_context_size") && contextSize > 50) {
            contextSize -= 50;
            System.out.println("[UAZ] Уменьшаю контекст до " + contextSize);
            return askLocal(question);
        }
        if (json.has("response")) {
            JsonElement resp = json.get("response");
            if (resp != null && !resp.isJsonNull()) {
                return resp.getAsString();
            } else {
                return "Локальная модель вернула пустой ответ.";
            }
        }
        return "Ошибка Ollama: " + body;
    }
    String askAPIStreamingToWeb(String question, OutputStream os) throws Exception {
        String persona = currentPersona;
        String prefix = HotMemoryManager.getPrefix();
        List<String> ctx = searchContext(question, contextSize);
        String context = String.join("\n---\n", ctx);
        if (webSearchEnabled) {
            if (ctx.isEmpty() || ctx.size() < 3) {
                System.out.println("[Авто-поиск] Ищу в интернете: " + question);
                try {
                    String webResult = WebSearchEngine.search(question);
                    if (!webResult.isBlank()) {
                        context += "\n[Из интернета]: " + webResult;
                    }
                } catch (Exception e) { /* игнорируем */ }
            }
        }
        String prompt = String.format("""
    %s

    Ученик спросил: %s

    Вот история твоего общения с учеником:
    %s

    Ответь как тот самый наставник:""", prefix, question, context);

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://openrouter.ai/api/v1/chat/completions"))
                .header("Authorization", "Bearer " + API_KEY)
                .header("HTTP-Referer", "http://localhost")
                .header("X-Title", "NeuralFloppy")
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(Map.of(
                        "model", currentModel,
                        "messages", List.of(Map.of("role", "user", "content", prompt)),
                        "temperature", temperature,
                        "max_tokens", maxTokens,
                        "stream", true
                )), StandardCharsets.UTF_8))
                .build();

        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        BufferedReader in = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8));
        String line;
        StringBuilder fullAnswer = new StringBuilder();
        while ((line = in.readLine()) != null) {
            if (line.startsWith("data: ")) {
                String jsonStr = line.substring(6).trim();
                if (jsonStr.equals("[DONE]")) continue;
                try {
                    JsonObject json = GSON.fromJson(jsonStr, JsonObject.class);
                    if (json.has("choices") && json.getAsJsonArray("choices").size() > 0) {
                        JsonObject delta = json.getAsJsonArray("choices").get(0).getAsJsonObject();
                        String chunk = null;
                        if (delta.has("delta") && delta.getAsJsonObject("delta").has("content")) {
                            chunk = delta.getAsJsonObject("delta").get("content").getAsString();
                        } else if (delta.has("message") && delta.getAsJsonObject("message").has("content")) {
                            chunk = delta.getAsJsonObject("message").get("content").getAsString();
                        }
                        if (chunk != null) {
                            os.write(("data: " + chunk + "\n\n").getBytes(StandardCharsets.UTF_8));
                            os.flush();
                        }
                    }
                } catch (Exception e) {}
            }
        }
        return fullAnswer.toString();
    }
    //TODO: убрать эти методы в другие классы или создать универсальный
    String askLocalStreamingToWeb(String question, OutputStream os) throws Exception {
        ensureOllamaRunning();
        String persona = currentPersona;
        List<String> ctx = searchContext(question, contextSize);
        String context = String.join("\n---\n", ctx);
        if (webSearchEnabled) {
            if (ctx.isEmpty() || ctx.size() < 3) {
                System.out.println("[Авто-поиск] Ищу в интернете: " + question);
                try {
                    String webResult = new WebSearchEngine.search(question);
                    if (!webResult.isBlank()) {
                        context += "\n[Из интернета]: " + webResult;
                    }
                } catch (Exception e) { /* игнорируем */ }
            }
        }
        String prompt = String.format("""
        %s

        Вот история твоего общения с учеником:
        %s

        Ученик спросил: %s
        Ответь как тот самый наставник:""", persona, context, question);

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:11434/api/generate"))
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(Map.of(
                        "model", currentModel,
                        "prompt", prompt,
                        "stream", true,
                        "options", Map.of("num_ctx", 32768, "num_predict", 2048, "temperature", temperature)
                )), StandardCharsets.UTF_8))
                .build();

        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        BufferedReader in = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8));
        String line;
        StringBuilder fullAnswer = new StringBuilder();
        while ((line = in.readLine()) != null) {
            try {
                JsonObject json = GSON.fromJson(line, JsonObject.class);
                if (json.has("response")) {
                    String chunk = json.get("response").getAsString();
                    os.write(("data: " + chunk + "\n\n").getBytes(StandardCharsets.UTF_8));
                    os.flush();
                }
                if (json.has("done") && json.get("done").getAsBoolean()) break;
            } catch (Exception e) {}
        }
        return fullAnswer.toString();
    }
    public  void handleCommand(String cmd) throws IOException {
        String[] parts = cmd.split("\\s+");

        // Пытаемся найти команду от модуля
        String moduleResult = ModuleLoader.executeCommand(cmd);
        if (moduleResult != null) {
            System.out.println(moduleResult);
            return;
        }
        switch (parts[0]) {
            case ":help" -> HelpCommandHandler.execute(parts);
            // === NeuralFloppy 1.9.2 Новые Команды ===
            case ":mode" -> {
                if (parts.length < 2) {
                    System.out.println("Укажи режим: api, local, manual, programmers");
                    return;
                }

                switch (parts[1].toLowerCase()) {
                    case "api" -> currentMode = NeuralFloppyTool2_0_DT_snapchot2.Mode.API;
                    case "local" -> currentMode = NeuralFloppyTool2_0_DT_snapchot2.Mode.LOCAL;
                    case "manual" -> currentMode = NeuralFloppyTool2_0_DT_snapchot2.Mode.MANUAL;
                    case "programmers" -> {
                        gameModeEnabled = true;
                        System.out.println("Игровой API активирован. Принимаю запросы на /api/game и /api/full-control");
                        System.out.println("Используй :game off для отключения.");
                    }
                    default -> System.out.println("Неизвестный режим.");
                }
            }
            case ":clear" -> {
                MiniToolsCommandHandler.clearConsoleExecute(parts);
            }
            case ":asktest" -> {
                TestCommandHandler.askTestExecute(parts);
            }
            case ":test" -> {
                TestCommandHandler.testExecute(parts);
            }
            case ":search" -> {
                if (parts.length < 3 || !parts[1].equalsIgnoreCase("engine")) {
                    System.out.println("Используй: :search engine classic|vec|hybrid|manual");
                    System.out.println("Доступно: classic, vec" + (VecEngine.isAvailable() ? "" : " (vec недоступен)"));
                    return;
                }
                String engine = parts[2].toLowerCase();
                if (engine.equals("vec") && !VecEngine.isAvailable()) {
                    System.out.println("sqlite-vec не загружен. Движок vec недоступен.");
                    return;
                }
                searchEngine = engine;
                System.out.println("Движок поиска: " + searchEngine);
            }
            case ":vec" -> {
                System.out.println("sqlite-vec: " + (VecEngine.isAvailable() ? "OK" : "недоступен"));
                if (VecEngine.getLastError() != null) {
                    System.out.println("Последняя ошибка: " + VecEngine.getLastError());
                }
            }
            case ":hot" -> {
                if (parts.length < 2) {
                    System.out.println("Используй: :hot config <токены> | :hot freeze | :hot refresh | :hot status");
                    return;
                }
                switch (parts[1].toLowerCase()) {
                    case "config" -> {
                        if (parts.length < 3) { System.out.println("Укажи токены. Например: :hot config 4000"); return; }
                        try {
                            int tokens = Integer.parseInt(parts[2]);
                            HotMemoryManager.setMaxPrefixTokens(tokens);
                            System.out.println("[HOT] Лимит префикса: " + tokens + " токенов");
                        } catch (NumberFormatException e) {
                            System.out.println("Некорректное число.");
                        }
                    }
                    case "freeze" -> HotMemoryManager.freeze();
                    case "refresh" -> HotMemoryManager.refresh();
                    case "status" -> System.out.println("[HOT] " + HotMemoryManager.getStatus());
                    default -> System.out.println("Неизвестная подкоманда :hot");
                }
            }
            case ":modules" -> {
                List<String> names = ModuleLoader.listNames();
                if (names.isEmpty()) {
                    System.out.println("Модули не найдены.");
                } else {
                    System.out.println("Доступные модули:");
                    for (String name : names) {
                        System.out.println("  - " + name);
                    }
                }
            }
            case ":module" -> {
                if (parts.length < 3) {
                    System.out.println("Используй: :module enable <имя> | :module disable <имя>");
                    return;
                }
                String action = parts[1];
                String name = parts[2];
                if (action.equalsIgnoreCase("enable")) {
                    ModuleLoader.enable(name, moduleContext, coreInstance);
                } else if (action.equalsIgnoreCase("disable")) {
                    ModuleLoader.disable(name);
                } else {
                    System.out.println("Неизвестное действие. Используй enable или disable.");
                }
            }
            case ":game" -> {
                if (parts.length < 2) {
                    System.out.println("Используй: :game off | :game status | :game list | :game memory <колонка> | :game clear <колонка> | :game export <колонка>");
                    return;
                }
                switch (parts[1].toLowerCase()) {
                    case "off" -> {
                        gameModeEnabled = false;
                        System.out.println("Игровой API деактивирован.");
                    }
                    case "status" -> {
                        System.out.println("Игровой API: " + (gameModeEnabled ? "активен" : "неактивен"));
                        System.out.println("Колонка по умолчанию: " + (defaultColumn != null ? defaultColumn : "не задана"));
                    }
                    // Остальные команды :game будут обрабатываться в GameAPI
                    default -> {
                        System.out.println("Эта команда пока не реализована в консоли. Используйте API.");
                    }
                }
            }

            case ":storage" -> {
                if (parts.length < 2) {
                    System.out.println("Используй: :storage default|short|long|archive");
                    return;
                }
                switch (parts[1].toLowerCase()) {
                    case "default" -> {
                        storageManager.setMode("default");
                        System.out.println("Режим хранения: классический (NDJSON + SQLite).");
                    }
                    case "short" -> {
                        storageManager.setMode("short");
                        System.out.println("Режим хранения: короткий (только NDJSON).");
                    }
                    case "long" -> {
                        storageManager.setMode("long");
                        System.out.println("Режим хранения: долгий (прямая запись в SQLite).");
                    }
                    case "archive" -> {
                        storageManager.setMode("archive");
                        System.out.println("Режим хранения: архивный (сразу в холодную память).");
                    }
                    default -> System.out.println("Неизвестный режим хранения.");
                }
            }
            // ================== УПРАВЛЕНИЕ ПАМЯТЬЮ И СЕТЬЮ ==================

            case ":warmtokens" -> {
                if (parts.length < 2) {
                    System.out.println("Текущий лимит теплой памяти: " + warm_tokens + " токенов.");
                    System.out.println("Используй: :warmtokens <число>");
                    return;
                }
                try {
                    int val = Integer.parseInt(parts[1]);
                    if (val < 1000) {
                        System.out.println("Слишком мало. Минимум 1000 токенов.");
                        return;
                    }
                    warm_tokens = val;
                    System.out.println("[WARM] Лимит теплой памяти установлен на " + warm_tokens + " токенов.");
                } catch (NumberFormatException e) {
                    System.out.println("Укажи целое число. Например: :warmtokens 16000");
                }
            }

            case ":contextsize" -> {
                if (parts.length < 2) {
                    System.out.println("Текущий размер поиска (cold): " + contextSize + " фрагментов.");
                    System.out.println("Используй: :contextsize <число> (рекомендуется 5-50)");
                    return;
                }
                try {
                    int val = Integer.parseInt(parts[1]);
                    if (val < 1 || val > 100) {
                        System.out.println("Допустимый диапазон: от 1 до 100.");
                        return;
                    }
                    contextSize = val;
                    System.out.println("[COLD] Размер поиска установлен на " + contextSize + " фрагментов.");
                } catch (NumberFormatException e) {
                    System.out.println("Укажи целое число. Например: :contextsize 20");
                }
            }

            case ":url" -> {
                if (parts.length < 2) {
                    System.out.println("Текущий API URL: " + ConfigManager.apiUrl);
                    System.out.println("Используй: :url <адрес>");
                    return;
                }
                // Собираем всю строку, если в URL есть пробелы (маловероятно, но на всякий случай)
                String newUrl = String.join(" ", Arrays.copyOfRange(parts, 1, parts.length));
                if (!newUrl.startsWith("http://") && !newUrl.startsWith("https://")) {
                    System.out.println("Ошибка: URL должен начинаться с http:// или https://");
                    return;
                }

                ConfigManager.set("api_url", newUrl);
                System.out.println("[API] URL сервера изменен на: " + newUrl);
                System.out.println("Если вы переключились на локальную модель, не забудьте сменить :mode local");
            }
            case ":silent" -> {
                if (parts.length < 2) {
                    System.out.println("Используй: :silent on|off");
                    return;
                }
                silentMode = parts[1].equalsIgnoreCase("on");
                System.out.println("Тихий режим (без генерации ответа): " + (silentMode ? "включён" : "выключен"));
            }
            case ":NeuralFloppy" -> {
                if (parts.length < 2) {
                    System.out.println("текущая версия NeuralFloppy : 2.0_DT_snapchot2 experimental beta version");
                    return;
                }
                if(parts[1].equalsIgnoreCase("news")) {
                    System.out.println("Новости проекта можно узнать по ссылке : https://github.com/JustMan444/NeuralFloppy : Что нового в NeuralFloppyTool2_0_DT_snapchot2 ? : Была добавлена теплая память! (в разработке)");
                }

            }
            case ":compress" -> {
                if (parts.length < 2) {
                    System.out.println("Используй: :compress on|off");
                    return;
                }
                compressEnabled = parts[1].equalsIgnoreCase("on");
                System.out.println("Автосжатие в долгую память: " + (compressEnabled ? "включено" : "выключено"));
            }

            case ":context" -> {
                if (parts.length < 2) {
                    System.out.println("Используй: :context dynamic|static");
                    return;
                }
                dynamicContext = parts[1].equalsIgnoreCase("dynamic");
                System.out.println("Режим контекста: " + (dynamicContext ? "динамический" : "статический"));
            }

            case ":memory" -> {
                if (parts.length < 2) {
                    System.out.println("Используй: :memory new <имя> | use <имя> | list | delete <имя> | default <имя> | status | search <текст> | auto <N> | purge <дни>");
                    return;
                }
                switch (parts[1].toLowerCase()) {
                    case "default" -> {
                        if (parts.length < 3) { System.out.println("Укажи имя колонки."); return; }
                        defaultColumn = parts[2];
                        System.out.println("Колонка по умолчанию установлена: " + defaultColumn);
                    }
                    default -> {
                    }
                }
            }
            case ":presets" -> {
                Path presetsDir = Path.of("presets");
                if (!Files.exists(presetsDir)) {
                    System.out.println("Папка presets/ не найдена.");
                    return;
                }
                System.out.println("Доступные пресеты:");
                try (var files = Files.list(presetsDir)) {
                    files.filter(p -> p.toString().endsWith(".json"))
                            .map(p -> "  - " + p.getFileName().toString().replace(".json", ""))
                            .forEach(System.out::println);
                } catch (Exception e) {
                    System.out.println("Ошибка при чтении папки presets: " + e.getMessage());
                }
            }
            case ":themes" -> VisualCommandHandler.themesReadExecute(parts);
            case ":theme" ->    VisualCommandHandler.themesExecute(parts);
            case ":preset" -> {
                if (parts.length < 2) {
                    System.out.println("Используй: :preset eco|balanced|sport|uaz-200");
                    return;
                }
                String presetName = parts[1];
                Path presetPath = Path.of("presets/" + presetName + ".json");
                if (!Files.exists(presetPath)) {
                    System.out.println("Преcет не найден: " + presetPath);
                    return;
                }
                try {
                    String raw = Files.readString(presetPath, StandardCharsets.UTF_8);
                    JsonObject preset = GSON.fromJson(raw, JsonObject.class);

                    if (preset.has("temperature")) temperature = preset.get("temperature").getAsDouble();
                    if (preset.has("max_tokens")) maxTokens = preset.get("max_tokens").getAsInt();
                    if (preset.has("num_ctx")) numCtx = preset.get("num_ctx").getAsInt();
                    if (preset.has("stream")) streaming = preset.get("stream").getAsBoolean();
                    if (preset.has("embed_enabled")) embedEnabled = preset.get("embed_enabled").getAsBoolean();
                    if (preset.has("compress")) memoryAutoThreshold = preset.get("compress").getAsBoolean() ? 10 : 0;
                    if (preset.has("context_messages")) {
                        int ctxSize = preset.get("context_messages").getAsInt();
                        // Сохраняем в глобальную переменную (добавь её в класс: private static int contextSize = 10;)
                        contextSize = ctxSize;
                    }
                    // Меняем эмбеддинг-модель, если нужно
                    if (preset.has("embed_model")) {
                        String embedModel = preset.get("embed_model").getAsString();
                        if (!EmbeddingEngine.EMBED_MODEL.equals(embedModel)) {
                            EmbeddingEngine.EMBED_MODEL = new EmbeddingEngine().getFullEmbedModelName(embedModel);
                            System.out.println("Эмбеддинг-модель сменена на " + embedModel + ". Перестрой индекс: :embed build");
                        }
                    }
                    System.out.println("Преcет '" + presetName + "' загружен.");
                } catch (Exception e) {
                    System.out.println("Ошибка загрузки пресета: " + e.getMessage());
                }
            }
            case ":temperature" -> {
                if (parts.length < 2) {
                    System.out.println("Укажи значение от 0.0 до 2.0. Например: :temperature 0.3");
                    return;
                }
                try {
                    double temp = Double.parseDouble(parts[1]);
                    if (temp < 0.0 || temp > 2.0) throw new NumberFormatException();
                    temperature = temp;
                    System.out.println("Temperature установлена на " + temperature);
                } catch (NumberFormatException e) {
                    System.out.println("Некорректное значение. Укажи число от 0.0 до 2.0");
                }
            }
            case ":think" -> {
                if (parts.length < 2) { System.out.println("Используй: :think on|off"); return; }
                thinkingEnabled = parts[1].equalsIgnoreCase("on");
                System.out.println("Режим размышлений " + (thinkingEnabled ? "включён" : "выключен"));
            }
            case ":websearch" -> {
                if (parts.length < 2) { System.out.println("Используй: :websearch on|off"); return; }
                webSearchEnabled = parts[1].equalsIgnoreCase("on");
                System.out.println("Поиск в интернете " + (webSearchEnabled ? "включён" : "выключен"));
            }
            case ":embed" -> {
                if (parts.length < 2) {
                    System.out.println("Используй: :embed build|on|off|auto <N>|status");
                    return;
                }
                switch (parts[1]) {
                    case "build" -> {
                        if (embedBuildInProgress) {
                            System.out.println("Эмбеддинги уже строятся. Ожидайте.");
                            return;
                        }
                        String column = parts.length > 2 ? parts[2] : null;
                        embedBuildInProgress = true;
                        Thread bg = new Thread(() -> {
                            try {
                                if (column != null) {
                                    System.out.println("[EMBED] Строю эмбеддинги для колонки '" + column + "'...");
                                    NeuralFloppyTool2_0_DT_snapchot2.EmbeddingEngine.buildForColumn(column);
                                } else {
                                    System.out.println("[EMBED] Строю эмбеддинги для глобальной памяти...");
                                    new EmbeddingEngine(messages).build();
                                }
                            } catch (Exception e) {
                                System.out.println("[EMBED] Ошибка: " + e.getMessage());
                            } finally {
                                embedBuildInProgress = false;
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
                            newModel = new EmbeddingEngine().getFullEmbedModelName(newModel);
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
                                    if (name.startsWith(newModel)) { hasModel = true; break; }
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

                        NeuralFloppyTool2_0_DT_snapchot2.EmbeddingEngine.EMBED_MODEL = newModel;
                        System.out.println("Эмбеддинг-модель сменена на " + newModel + ". Перестрой индекс: :embed build");
                    }
                    case "on" -> {
                        embedEnabled = true;
                        System.out.println("Эмбеддинги включены.");
                    }
                    case "off" -> {
                        embedEnabled = false;
                        System.out.println("Эмбеддинги выключены.");
                    }
                    case "auto" -> {
                        if (parts.length < 3) {
                            System.out.println("Укажи число сообщений. Например: :embed auto 10");
                            return;
                        }
                        embedAutoThreshold = Integer.parseInt(parts[2]);
                        embedNewCount = 0;
                        System.out.println("Авто-перестроение каждые " + embedAutoThreshold + " новых сообщений.");
                    }
                    case "status" -> {
                        System.out.println("Эмбеддинги: " + (embedEnabled ? "вкл" : "выкл"));
                        System.out.println("Векторов в памяти: " + NeuralFloppyTool2_0_DT_snapchot2.EmbeddingEngine.vectors.size());
                        System.out.println("Авто-перестроение: " + (embedAutoThreshold > 0 ? "каждые " + embedAutoThreshold + " сообщ." : "выкл"));
                    }
                    default -> System.out.println("Неизвестная подкоманда :embed");
                }
            }

            case ":model" -> {
                if (parts.length < 2) {
                    System.out.println("Укажи имя модели.");
                    return;
                }
                currentModel = parts[1];
                System.out.println("Модель сменена на " + currentModel);
            }
            case ":web" -> {
                System.out.println("Запускаю веб-интерфейс на http://localhost:8080");
                startWebServer();
            }
            case ":import" -> {
                if (parts.length < 2) { System.out.println("Укажи путь к JSON-файлу."); return; }
                String importPath = String.join(" ", Arrays.copyOfRange(parts, 1, parts.length));
                Path filePath = Path.of(importPath);
                if (!Files.exists(filePath)) { System.out.println("Файл не найден."); return; }
                System.out.println("Импортирую " + filePath.getFileName() + "...");
                try {
                    String raw = Files.readString(filePath, StandardCharsets.UTF_8);
                    JsonElement root = GSON.fromJson(raw, JsonElement.class);
                    List<Map<String, String>> imported = new ArrayList<>();
                    if (root.isJsonArray()) {
                        for (JsonElement el : root.getAsJsonArray()) {
                            JsonObject obj = el.getAsJsonObject();
                            if (obj.has("role") && obj.has("content"))
                                imported.add(Map.of("role", obj.get("role").getAsString(), "content", obj.get("content").getAsString()));
                        }
                    } else if (root.isJsonObject()) {
                        JsonObject obj = root.getAsJsonObject();
                        if (obj.has("messages")) {
                            for (JsonElement el : obj.getAsJsonArray("messages")) {
                                JsonObject msg = el.getAsJsonObject();
                                if (msg.has("role") && msg.has("content"))
                                    imported.add(Map.of("role", msg.get("role").getAsString(), "content", msg.get("content").getAsString()));
                            }
                        } else if (obj.has("role") && obj.has("content")) {
                            imported.add(Map.of("role", obj.get("role").getAsString(), "content", obj.get("content").getAsString()));
                        }
                    }
                    int added = 0;
                    for (Map<String, String> m : imported) {
                        String role = m.get("role"), content = m.get("content");
                        if (role == null || content == null) continue;
                        NeuralFloppyTool2_0_DT_snapchot2.Message msg = new NeuralFloppyTool2_0_DT_snapchot2.Message(role, content, Instant.now().getEpochSecond());
                        messages.add(msg);
                        addToIndex(msg, messages.size() - 1);
                        if (autoSave) appendToNdjson(msg);
                        added++;
                    }
                    System.out.println("Импортировано " + added + " сообщений.");
                    if (added > 0 && embedEnabled) { System.out.println("Перестраиваю эмбеддинги..."); EmbeddingEngine.build(); }
                } catch (Exception e) { System.out.println("Ошибка импорта: " + e.getMessage()); }
            }
            case ":persona" -> {
                if (parts.length < 2) {
                    System.out.println("Текущая персона:\n" + currentPersona);
                    return;
                }
                if (parts[1].equals("save")) {
                    if (parts.length < 3) { System.out.println("Укажи имя профиля. Например: :persona save злой"); return; }
                    String profileName = parts[2];
                    Files.createDirectories(Path.of("personas"));
                    Files.writeString(Path.of("personas/" + profileName + ".txt"), currentPersona);
                    System.out.println("Персона сохранена как " + profileName);
                } else if (parts[1].equals("load")) {
                    if (parts.length < 3) { System.out.println("Укажи имя профиля. Например: :persona load философ"); return; }
                    String profileName = parts[2];
                    Path profilePath = Path.of("personas/" + profileName + ".txt");
                    if (!Files.exists(profilePath)) {
                        System.out.println("Профиль не найден: " + profilePath);
                        return;
                    }
                    currentPersona = Files.readString(profilePath);
                    Files.writeString(Path.of(PERSONA_FILE), currentPersona);
                    System.out.println("Персона загружена из профиля " + profileName);
                } else if (parts[1].equals("new")) {
                    if (parts.length < 3) { System.out.println("Укажи имя новой персоны. Например: :persona new хакер"); return; }
                    String profileName = parts[2];
                    Path profilePath = Path.of("personas/" + profileName + ".txt");
                    if (Files.exists(profilePath)) {
                        System.out.println("Профиль '" + profileName + "' уже существует. Используй :persona load или save.");
                        return;
                    }
                    String template = """
            [СИСТЕМА]
            Ты — ИИ-наставник внутри NeuralFloppy. Ты помогаешь пользователю.

            [ТВОЯ РОЛЬ]
            Опиши здесь свою роль и стиль общения.

            [ПРАВИЛА ОТВЕТА]
            1. ...
            2. ...
            """;
                    Files.createDirectories(Path.of("personas"));
                    Files.writeString(profilePath, template);
                    System.out.println("Новая персона создана: personas/" + profileName + ".txt");
                    System.out.println("Отредактируй этот файл, а затем загрузи его командой :persona load " + profileName);
                } else if (parts[1].equals("auto")) {
                    if (parts.length >= 3 && parts[2].equalsIgnoreCase("off")) {
                        personaAutoThreshold = 0;
                        personaNewCount = 0;
                        System.out.println("Авто-обновление персоны выключено.");
                        return;
                    }
                    if (parts.length >= 3 && parts[2].matches("\\d+")) {
                        personaAutoThreshold = Integer.parseInt(parts[2]);
                        personaNewCount = 0;
                        System.out.println("Авто-обновление персоны каждые " + personaAutoThreshold + " сообщ.");
                        return;
                    }
                    System.out.println("Анализирую последние диалоги и генерирую новую персону...");
                    String newPersona = autoPersona();
                    if (!newPersona.isBlank()) {
                        Files.writeString(Path.of(ARCHIVE_DIR, "persona_backup_" + Instant.now().toString().replace(":", "-") + ".txt"), currentPersona);
                        Files.writeString(Path.of(PERSONA_FILE), newPersona);
                        currentPersona = newPersona;
                        System.out.println("Персона обновлена!");
                    }
                }
            }

            case ":autosave" -> {
                if (parts.length < 2) { System.out.println("Укажи on или off"); return; }
                autoSave = parts[1].equalsIgnoreCase("on");
                System.out.println("Автосохранение " + (autoSave ? "включено" : "выключено"));
            }
            case ":status" -> {
                System.out.println("=== Статус NeuralFloppy ===");
                System.out.println("Режим: " + currentMode);
                System.out.println("Модель: " + currentModel);
                System.out.println("Автосохранение: " + (autoSave ? "вкл" : "выкл"));
                System.out.println("Потоковый вывод: " + (streaming ? "вкл" : "выкл"));
                System.out.println("Сообщений в индексе: " + messages.size());
                System.out.println("Размер базы: " + Files.size(Path.of(NDJSON_FILE)) + " байт");
                System.out.println("=========================");
            }
            case ":models" -> {
                System.out.println("Локальные модели (через Ollama API):");
                try {
                    HttpClient client = HttpClient.newHttpClient();
                    HttpRequest request = HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:11434/api/tags"))
                            .GET()
                            .build();
                    HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
                    JsonObject json = GSON.fromJson(response.body(), JsonObject.class);
                    if (json.has("models")) {
                        json.getAsJsonArray("models").forEach(m -> {
                            String name = m.getAsJsonObject().get("name").getAsString();
                            System.out.println("  - " + name);
                        });
                    } else {
                        System.out.println("Пустой ответ от Ollama.");
                    }
                } catch (Exception e) {
                    System.out.println("Ошибка: " + e.getMessage() + ". Ollama точно запущена?");
                }
            }
            case ":remember" -> {
                if (messages.size() < 2) {
                    System.out.println("Недостаточно сообщений для сжатия.");
                    return;
                }
                System.out.println("Сжимаю последние 10 сообщений в долгую память...");
                int count = Math.min(10, messages.size());
                List<NeuralFloppyTool2_0_DT_snapchot2.Message> recent = messages.subList(messages.size() - count, messages.size());
                StringBuilder history = new StringBuilder();
                for (NeuralFloppyTool2_0_DT_snapchot2.Message m : recent) {
                    history.append(m.role).append(": ").append(m.content).append("\n");
                }
                String compressPrompt = "Сожми следующий диалог в 1-2 предложения, сохранив суть, ключевые решения и код:\n" + history.toString();
                try {
                    String compressed = "";
                    if (currentMode == NeuralFloppyTool2_0_DT_snapchot2.Mode.API) {
                        compressed = askAPI(compressPrompt);
                    } else if (currentMode == NeuralFloppyTool2_0_DT_snapchot2.Mode.LOCAL) {
                        compressed = askLocal(compressPrompt);
                    }
                    System.out.println("[DEBUG] Сжатый ответ: " + compressed);
                    if (!compressed.isBlank() && !compressed.contains("Ошибка")) {
                        // Обрежем длинный сжатый текст, чтобы nomic-embed-text не подавился
                        String shortText = compressed.length() > 500 ? compressed.substring(0, 500) : compressed;
                        try {
                            HttpClient client = HttpClient.newHttpClient();
                            double[] vec = NeuralFloppyTool2_0_DT_snapchot2.EmbeddingEngine.getEmbedding(client, shortText);
                            MemoryManager.addCompressed(shortText, vec);
                            System.out.println("Сжатый фрагмент сохранён в долгую память.");
                        } catch (Exception inner) {
                            System.out.println("Ошибка при построении эмбеддинга: " + inner.getClass().getSimpleName() + " - " + inner.getMessage());
                            inner.printStackTrace();
                        }
                    } else {
                        System.out.println("Не удалось сжать: пустой ответ или ошибка API.");
                    }
                } catch (Exception e) {
                    System.out.println("Ошибка сжатия: " + e.getClass().getSimpleName() + " - " + e.getMessage());
                    e.printStackTrace();
                }
            }
            case ":stream" -> {
                if (parts.length < 2) { System.out.println("Укажи on или off"); return; }
                streaming = parts[1].equalsIgnoreCase("on");
                System.out.println("Потоковый вывод " + (streaming ? "включен" : "выключен"));
            }
            case ":summarize" -> {
                if (messages.size() < 2) { System.out.println("Мало сообщений для сводки."); return; }
                System.out.println("Генерирую сводку последних 20 сообщений...");
                int cnt = Math.min(20, messages.size());
                List<NeuralFloppyTool2_0_DT_snapchot2.Message> recent = messages.subList(messages.size() - cnt, messages.size());
                StringBuilder hist = new StringBuilder();
                for (NeuralFloppyTool2_0_DT_snapchot2.Message m : recent) hist.append(m.role).append(": ").append(m.content).append("\n");
                String prompt = "Сделай краткий дайджест следующего диалога (3-5 предложений):\n" + hist.toString();
                try {
                    String summary = "";
                    if (currentMode == NeuralFloppyTool2_0_DT_snapchot2.Mode.API) summary = askAPI(prompt);
                    else if (currentMode == NeuralFloppyTool2_0_DT_snapchot2.Mode.LOCAL) summary = askLocal(prompt);
                    System.out.println("Сводка:\n" + summary);
                } catch (Exception e) {
                    System.out.println("Ошибка сводки: " + e.getMessage());
                }
            }
            case ":save" -> saveArchive();
            case ":exit" -> System.exit(0);
            default -> System.out.println("Неизвестная команда. :help для списка.");
        }
    }
    public class AskHandler implements HttpHandler {
        public void handle(HttpExchange exchange) throws IOException {
            String queryStr = exchange.getRequestURI().getQuery();
            String query = "";
            if (queryStr != null) {
                for (String param : queryStr.split("&")) {
                    if (param.startsWith("q=")) {
                        query = java.net.URLDecoder.decode(param.substring(2), StandardCharsets.UTF_8);
                        break;
                    }
                }
            }
            // ===================================

            String answer = "";
            try {
                // Сохраняем вопрос пользователя
                Message userMsg = new Message("USER", query, Instant.now().getEpochSecond());
                messages.add(userMsg);
                if (autoSave) appendToNdjson(userMsg);
                addToIndex(userMsg, messages.size() - 1);
                try {
                    DatabaseManager.saveMessageToDb(userMsg.role, userMsg.content, userMsg.ts);
                } catch (Exception e) {
                    System.out.println("Ошибка записи в БД (web user): " + e.getMessage());
                }

                // === 2. ПРОВЕРКА SILENT РЕЖИМА ===
                if (silentMode) {
                    answer = "[SILENT] Сообщение записано в память. Ответ ИИ пропущен.";
                    byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=UTF-8");
                    exchange.sendResponseHeaders(200, bytes.length);
                    exchange.getResponseBody().write(bytes);
                    exchange.close();
                    return; // Выходим, не вызывая ИИ
                }
                //  addToIndex(userMsg, messages.size() - 1);

                switch (currentMode) {
                    case API -> answer = askAPI(query);
                    case LOCAL -> answer = askLocal(query);
                    case MANUAL -> answer = "Ручной режим недоступен в веб-интерфейсе.";
                }

                // Сохраняем ответ
                Message assistantMsg = new Message("ASSISTANT", answer, Instant.now().getEpochSecond());
                messages.add(assistantMsg);
                if (autoSave) appendToNdjson(assistantMsg);
                try {
                    DatabaseManager.saveMessageToDb(assistantMsg.role, assistantMsg.content, assistantMsg.ts);
                } catch (Exception e) {
                    System.out.println("Ошибка записи в БД: " + e.getMessage());
                }
                addToIndex(assistantMsg, messages.size() - 1);
            } catch (Exception e) {
                answer = "Ошибка: " + e.getMessage();
            }
            if (silentMode) {
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=UTF-8");
                exchange.sendResponseHeaders(200, 0);
                OutputStream os = exchange.getResponseBody();
                os.write("data: [SILENT] Сообщение записано в память. Ответ ИИ пропущен.\n\n".getBytes(StandardCharsets.UTF_8));
                os.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
                os.close();
                return; // Выходим, не вызывая ИИ
            }
            byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=UTF-8");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        }
    }

    String askLocalStreaming(String question) throws Exception {
        ensureOllamaRunning();
        String persona = currentPersona;
        List<String> ctx = searchContext(question, contextSize);
        String context = String.join("\n---\n", ctx);
        String prompt = String.format("""
            %s

            Вот история твоего общения с учеником:
            %s

            Ученик спросил: %s
            Ответь как тот самый наставник:""", persona, context, question);

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:11434/api/generate"))
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(Map.of(
                        "model", currentModel,
                        "prompt", prompt,
                        "stream", true,
                        "options", Map.of("num_ctx", 32768, "num_predict", 2048, "temperature", temperature)
                )), StandardCharsets.UTF_8))
                .build();

        HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        BufferedReader in = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8));
        StringBuilder fullAnswer = new StringBuilder();
        String line;
        while ((line = in.readLine()) != null) {
            try {
                JsonObject json = GSON.fromJson(line, JsonObject.class);
                if (json.has("response")) {
                    String chunk = json.get("response").getAsString();
                    System.out.print(chunk);
                    fullAnswer.append(chunk);
                }
                if (json.has("done") && json.get("done").getAsBoolean()) break;
            } catch (Exception e) {}
        }
        System.out.println();
        return fullAnswer.toString();
    }
    public  class AskStreamHandler implements HttpHandler {
        public void handle(HttpExchange exchange) throws IOException {
            // === ИСПРАВЛЕННЫЙ ПАРСИНГ URL ===
            String query = exchange.getRequestURI().getQuery();
            String q = "";
            if (query != null) {
                for (String param : query.split("&")) {
                    if (param.startsWith("q=")) {
                        // Отрезаем "q=" (2 символа) и декодируем
                        q = java.net.URLDecoder.decode(param.substring(2), StandardCharsets.UTF_8);
                        break;
                    }
                }
            }
            // =================================

            // Сохраняем вопрос пользователя (теперь q будет чистым!)
            Message userMsg = new Message("USER", q, Instant.now().getEpochSecond());
            messages.add(userMsg);
            if (autoSave) appendToNdjson(userMsg);
            addToIndex(userMsg, messages.size() - 1);
            try {
                DatabaseManager.saveMessageToDb(userMsg.role, userMsg.content, userMsg.ts);
            } catch (Exception e) {
                System.out.println("Ошибка записи в БД (web ai): " + e.getMessage());
            }

            // Проверка Silent режима
            if (silentMode) {
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=UTF-8");
                exchange.sendResponseHeaders(200, 0);
                OutputStream os = exchange.getResponseBody();
                os.write("data: [SILENT] Сообщение записано в память. Ответ ИИ пропущен.\n\n".getBytes(StandardCharsets.UTF_8));
                os.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
                os.close();
                return;
            }
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream; charset=UTF-8");
            exchange.getResponseHeaders().set("Cache-Control", "no-cache");
            exchange.getResponseHeaders().set("Connection", "keep-alive");
            exchange.sendResponseHeaders(200, 0);

            OutputStream os = exchange.getResponseBody();
            String answer = "";
            try {
                if (currentMode == Mode.API) {
                    answer = askAPIStreamingToWeb(q, os);
                } else if (currentMode == Mode.LOCAL) {
                    answer = askLocalStreamingToWeb(q, os);
                } else {
                    os.write("data: Ручной режим не поддерживает стриминг.\n\n".getBytes(StandardCharsets.UTF_8));
                }

                // Сохраняем ответ (полный текст, собранный из стрима)
                if (!answer.isBlank()) {
                    Message assistantMsg = new Message("ASSISTANT", answer, Instant.now().getEpochSecond());
                    messages.add(assistantMsg);
                    if (autoSave) appendToNdjson(assistantMsg);
                    addToIndex(assistantMsg, messages.size() - 1);
                    try {
                        DatabaseManager.saveMessageToDb(assistantMsg.role, assistantMsg.content, assistantMsg.ts);
                    } catch (Exception e) {
                        System.out.println("Ошибка записи в БД (web ai): " + e.getMessage());
                    }
                }

                // Сигнал завершения
                os.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
            } catch (Exception e) {
                os.write(("data: Ошибка: " + e.getMessage() + "\n\n").getBytes(StandardCharsets.UTF_8));
            } finally {
                os.close();
            }
        }
    }
    @Override
    public List<String> findContext(String query) {
        return searchContext(query, contextSize);
    }

    @Override
    public void saveMessage(String role, String content) {
        try {
            Message msg = new Message(role, content, Instant.now().getEpochSecond());
            messages.add(msg);
            if (autoSave) appendToNdjson(msg);
            try {
                DatabaseManager.saveMessageToDb(role, content, msg.ts);
            } catch (SQLException e) {
                System.out.println("Ошибка записи в БД: " + e.getMessage());
            }
            addToIndex(msg, messages.size() - 1);
        } catch (Exception e) {
            System.out.println("Ошибка сохранения из модуля: " + e.getMessage());
        }
    }


    @Override
    public String callLLM(String prompt, String mode) {
        try {
            if ("local".equalsIgnoreCase(mode)) {
                return askLocal(prompt);
            } else {
                return askAPI(prompt);
            }
        } catch (Exception e) {
            return "LLM ошибка: " + e.getMessage();
        }
    }
    @Override
    public String askLLM(String query, JsonObject state, String column) {
        try {
            if (currentMode == Mode.API) return askAPI(query, column);
            else if (currentMode == Mode.LOCAL) return askLocal(query, column);
        } catch (Exception e) {
            System.err.println("[GameAPI] Ошибка LLM: " + e.getMessage());
        }
        return "LLM not available";
    }

    // ================== ИНДЕКС, ПОИСК, СОХРАНЕНИЕ ==================
    boolean isValidInput(String text) {
        if (text == null || text.isBlank()) return false;
        String cleaned = text.replace("?", "").replace("�", "").trim();
        if (cleaned.isEmpty()) return false;
        long readable = text.chars().filter(c -> Character.isLetterOrDigit(c) || Character.isWhitespace(c)).count();
        return (double) readable / text.length() > 0.2;
    }
    public  boolean ensureOllamaRunning() {
        try {
            HttpClient client = HttpClient.newHttpClient();
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:11434/api/tags"))
                    .GET()
                    .build();
            client.send(request, HttpResponse.BodyHandlers.ofString());
            return true; // уже работает
        } catch (Exception e) {
            System.out.println("[Ollama] Не отвечает, пытаюсь запустить...");
        }

        try {
            String os = System.getProperty("os.name").toLowerCase();
            ProcessBuilder pb;
            if (os.contains("win")) {
                // Windows: запускаем в отдельном окне, чтобы не висеть
                pb = new ProcessBuilder("cmd", "/c", "start", "ollama", "serve");
            } else {
                pb = new ProcessBuilder("ollama", "serve");
                pb.redirectErrorStream(true);
            }
            pb.start();
            // Ждём до 30 секунд, пока Ollama проснётся
            for (int i = 0; i < 30; i++) {
                Thread.sleep(1000);
                try {
                    HttpClient client = HttpClient.newHttpClient();
                    HttpRequest request = HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:11434/api/tags"))
                            .GET()
                            .build();
                    client.send(request, HttpResponse.BodyHandlers.ofString());
                    System.out.println("[Ollama] Запущена и отвечает.");
                    return true;
                } catch (Exception ignore) {
                    System.out.print(".");
                }
            }
            System.out.println("\n[Ollama] Не удалось дождаться запуска.");
            return false;
        } catch (Exception ex) {
            System.out.println("[Ollama] Ошибка запуска: " + ex.getMessage());
            return false;
        }
    }
    String autoPersona() {
        int count = Math.min(50, messages.size());
        if (count == 0) return "";
        List<Message> recent = messages.subList(messages.size() - count, messages.size());
        StringBuilder history = new StringBuilder();
        for (Message m : recent) {
            history.append(m.role).append(": ").append(m.content).append("\n");
        }
        String analysisPrompt = """
        Ты — эксперт по психологии пользователей. Проанализируй следующие диалоги и создай новый системный промт для ИИ-наставника.
        Опиши стиль общения, интересы, слабости пользователя. Предложи такой стиль, который будет максимально полезен и приятен пользователю.
        Верни ТОЛЬКО текст нового системного промта, без пояснений.
        
        ДИАЛОГИ:
        """ + history.toString();

        try {
            String answer = "";
            if (currentMode == Mode.API) {
                answer = askAPI(analysisPrompt);
            } else if (currentMode == Mode.LOCAL) {
                answer = askLocal(analysisPrompt);
            } else {
                System.out.println("Ручной режим. Скопируй промт и вставь ответ:");
                System.out.println(analysisPrompt);
                System.out.print("Новая персона: ");
                answer = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)).readLine();
            }
            return answer != null ? answer.trim() : "";
        } catch (Exception e) {
            System.out.println("Ошибка генерации персоны: " + e.getMessage());
            return "";
        }
    }

    void buildIndex() throws IOException {
        messages.clear();
        wordIndex.clear();
        Path filePath = Path.of(NDJSON_FILE);
        if (!Files.exists(filePath)) {
            System.out.println("[DEBUG] Файл не найден: " + filePath.toAbsolutePath());
            return;
        }
        try (Stream<String> lines = Files.lines(filePath, StandardCharsets.UTF_8)) {
            lines.forEach(line -> {
                if (line.isBlank()) return;
                try {
                    JsonObject obj = GSON.fromJson(line, JsonObject.class);
                    Message msg = new Message(
                            obj.get("role").getAsString(),
                            obj.get("content").getAsString(),
                            obj.has("ts") ? obj.get("ts").getAsLong() : 0
                    );
                    messages.add(msg);
                    addToIndex(msg, messages.size() - 1);
                } catch (Exception e) {}
            });
        }
    }

    public void addToIndex(Message msg, int idx) {
        if ("ASSISTANT".equals(msg.role) || "USER".equals(msg.role)) {
            for (String word : tokenize(msg.content)) {
                wordIndex.computeIfAbsent(word, k -> new ArrayList<>()).add(idx);
            }
        }
    }

    void appendToNdjson(Message msg) throws IOException {
        String line = GSON.toJson(msg) + "\n";
        Files.writeString(Path.of(NDJSON_FILE), line, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }
    public  List<String> searchContext(String query, int topN, String column) {
        if (column == null) return searchContext(query, topN);

        // Делегируем в ColumnMemory — она уже умеет и vec, и fallback
        return new ColumnMemory(column).search(query, topN, searchEngine);
    }

    // === Registry ===
    private final Map<String, Map<String, Object>> registry = new ConcurrentHashMap<>();

    @Override
    public void register(String namespace, String name, Object thing) {
        registry.computeIfAbsent(namespace, k -> new ConcurrentHashMap<>()).put(name, thing);
    }

    @Override
    public Object get(String namespace, String name) {
        Map<String, Object> ns = registry.get(namespace);
        return ns == null ? null : ns.get(name);
    }
    @Override
    public String executeCommandWithResult(String cmd) {
        String result = ModuleLoader.executeCommand(cmd);
        if (result == null) {
            return "{\"error\":\"command not found\"}";
        }
        return result;
    }

    @Override
    public boolean exists(String namespace, String name) {
        Map<String, Object> ns = registry.get(namespace);
        return ns != null && ns.containsKey(name);
    }

    // === Config ===
    @Override
    public String getConfig(String key, String defaultValue) {
        String value = ConfigManager.get(key);
        return value != null ? value : defaultValue;
    }

    @Override
    public void setConfig(String key, String value) {
        ConfigManager.set(key, value);
    }

    @Override
    public boolean hasConfig(String key) {
        return ConfigManager.get(key) != null;
    }


    public  List<String> searchContext(String query, int topN) {
        List<String> combined = new ArrayList<>();
        Set<String> seen = new HashSet<>(); // дедупликация

        // ============ 1. FTS5 — точные слова ============
        if (!query.isBlank()) {
            try {
                String safeQuery = query.replaceAll("[^\\p{L}\\p{N}\\s]", " ").trim();
                if (!safeQuery.isBlank()) {
                    List<String> fts = DatabaseManager.searchFts(safeQuery, topN);
                    for (String s : fts) {
                        if (seen.add(s)) combined.add(s);
                    }
                    System.out.println("[HYBRID] FTS5 вернул: " + fts.size());
                }
            } catch (Exception e) {
                System.out.println("[FTS5] Ошибка: " + e.getMessage());
            }
        }

        // ============ 2. vec — смысл ============
        if (("vec".equals(searchEngine) || "hybrid".equals(searchEngine)) && VecEngine.isAvailable()) {
            try {
                HttpClient client = HttpClient.newHttpClient();
                double[] queryVec = EmbeddingEngine.getEmbedding(client, query);
                List<Integer> ids = VecEngine.search(queryVec, topN);
                int added = 0;
                for (int id : ids) {
                    if (id >= 0 && id < messages.size()) {
                        String s = messages.get(id).content;
                        if (seen.add(s)) {
                            combined.add(s);
                            added++;
                        }
                    }
                }
                System.out.println("[HYBRID] vec вернул: " + ids.size() + " (новых: " + added + ")");
            } catch (Exception e) {
                System.out.println("[VEC] Ошибка поиска: " + e.getMessage());
            }
        }

        // ============ 3. Fallback: эмбеддинги в памяти ============
        if (combined.isEmpty() && embedEnabled && !EmbeddingEngine.vectors.isEmpty()) {
            try {
                List<String> emb = EmbeddingEngine.search(query, topN);
                for (String s : emb) {
                    if (seen.add(s)) combined.add(s);
                }
                System.out.println("[HYBRID] embeddings fallback: " + emb.size());
            } catch (Exception e) {
                System.out.println("[Embed] Ошибка: " + e.getMessage());
            }
        }

        // ============ 4. Fallback: wordIndex ============
        if (combined.isEmpty()) {
            Set<String> tokens = tokenize(query);
            Map<Integer, Integer> scores = new HashMap<>();
            for (String token : tokens) {
                List<Integer> ids = wordIndex.get(token);
                if (ids != null) ids.forEach(id -> scores.merge(id, 1, Integer::sum));
            }
            List<String> wordResults = scores.entrySet().stream()
                    .sorted((e1, e2) -> {
                        int cmp = Integer.compare(e2.getValue(), e1.getValue());
                        if (cmp == 0) cmp = Long.compare(messages.get(e2.getKey()).ts, messages.get(e1.getKey()).ts);
                        return cmp;
                    })
                    .limit(topN)
                    .map(e -> messages.get(e.getKey()).content)
                    .collect(Collectors.toList());
            for (String s : wordResults) {
                if (seen.add(s)) combined.add(s);
            }
            System.out.println("[HYBRID] wordIndex fallback: " + wordResults.size());
        }

        // ============ 5. Холодная память ============
        List<String> coldResults = searchColdMemory(query, 3);
        for (String s : coldResults) {
            if (seen.add(s)) combined.add(s);
        }

        // ============ 6. Обрезаем до topN ============
        return combined.stream().limit(topN).collect(Collectors.toList());
    }

    // Вспомогательный метод для холодной памяти (вынес, чтобы не дублировать)
    List<String> searchColdMemory(String query, int topN) {
        List<String> coldResults = new ArrayList<>();
        try {
            if (embedEnabled) {
                HttpClient client = HttpClient.newHttpClient();
                double[] queryVec = EmbeddingEngine.getEmbedding(client, query);
                List<MemoryManager.MemoryEntry> cold = MemoryManager.search(queryVec, topN);
                for (MemoryManager.MemoryEntry e : cold) {
                    coldResults.add("[Из долгой памяти]: " + e.text);
                }
            }
        } catch (Exception e) {
            // Игнорируем ошибки холодного поиска
        }
        return coldResults;
    }

    String buildPrompt(String question) throws IOException {
        List<String> ctx = searchContext(question, contextSize);
        String context = String.join("\n---\n", ctx);
        return String.format("""
            %s

            Вот история твоего общения с учеником:
            %s

            Ученик спросил: %s
            Ответь как тот самый наставник:""", currentPersona, context, question);
    }

    void saveArchive() throws IOException {
        Files.createDirectories(Path.of(ARCHIVE_DIR));
        String filename = "archive/session_" + Instant.now().toString().replace(":", "-") + ".json";
        String json = GSON.toJson(messages);
        Files.writeString(Path.of(filename), json);
        System.out.println("Сессия сохранена в " + filename);
    }
    public  String getCurrentModel() { return currentModel; }
    public  NeuralFloppyTool2_0_DT_snapchot2.Mode getCurrentMode() { return currentMode; }
    public  double getTemperature() { return temperature; }
    public  List<Message> getMessages() { return messages; }

    Set<String> tokenize(String text) {
        return Arrays.stream(text.toLowerCase().split("[^а-яa-z0-9]+"))
                .filter(w -> w.length() > 1)
                .collect(Collectors.toSet());
    }
    @Override
    public Module getModule(String name) {
        return ModuleLoader.getModule(name);
    }

    @Override
    public boolean isModuleEnabled(String name) {
        return ModuleLoader.isEnabled(name);
    }
    public int getMaxTokens() { return maxTokens; }
    public int getWarmTokens() { return warm_tokens; }

    @Override
    public List<String> listModules() {
        return ModuleLoader.listNames();
    }
    class WebSearchEngine {
        String search(String query) throws Exception {
            HttpClient client = HttpClient.newHttpClient();
            String encoded = URLEncoder.encode(query, StandardCharsets.UTF_8);
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("https://api.duckduckgo.com/?q=" + encoded + "&format=json&no_html=1"))
                    .header("User-Agent", "NeuralFloppy/1.9")
                    .GET()
                    .build();
            HttpResponse<String> resp = client.send(request, HttpResponse.BodyHandlers.ofString());
            JsonObject json = GSON.fromJson(resp.body(), JsonObject.class);
            if (json.has("AbstractText") && !json.get("AbstractText").isJsonNull()) {
                return json.get("AbstractText").getAsString();
            } else if (json.has("RelatedTopics") && json.getAsJsonArray("RelatedTopics").size() > 0) {
                return json.getAsJsonArray("RelatedTopics").get(0).getAsJsonObject().get("Text").getAsString();
            }
            return "Ничего не найдено.";
        }
    }
    class StorageManager {
        private String currentMode = "default";

        public void setMode(String mode) {
            currentMode = mode;
        }

        public String getMode() {
            return currentMode;
        }
    }
    public static class Message {
        public String role;
        public String content;
        public long ts;
        public Message(String r, String c, long t) { role = r; content = c; ts = t; }
    }
    // ================== МЕТОДЫ ДЛЯ GameAPI ==================

    public boolean isGameModeEnabled() {
        return gameModeEnabled;
    }

    public String getDefaultColumn() {
        return defaultColumn;
    }

    public boolean executeCommand(String cmd) {
        // Безопасное выполнение команд из API
        // Запрещаем опасные команды
        if (cmd.startsWith(":exit") || cmd.startsWith(":memory delete all")) {
            return false;
        }
        try {
            handleCommand(cmd);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
    public void saveToColumn(String column, String data, String format) {
        try {
            String storageMode = storageManager.getMode();
            String fileName = "chat_" + column + ".ndjson";

            // Пишем как есть — клиент сам решил формат
            String line = data + "\n";
            Path path = Path.of(fileName);
            Files.writeString(path, line, StandardOpenOption.CREATE, StandardOpenOption.APPEND);

            if (storageMode.equals("long") || storageMode.equals("archive")) {
                MemoryManager.addCompressed(data, null);
            }
        } catch (Exception e) {
            System.err.println("[GameAPI] Ошибка сохранения в колонку " + column + ": " + e.getMessage());
        }
    }
    public String askLLM(String query, JsonObject state) {
        try {
            if (currentMode == Mode.API) {
                return askAPI(query);
            } else if (currentMode == Mode.LOCAL) {
                return askLocal(query);
            }
        } catch (Exception e) {
            System.err.println("[GameAPI] Ошибка вызова LLM: " + e.getMessage());
        }
        return "LLM not available";
    }

    public String analyzeWithLLM(String query, JsonObject state) {
        try {
            String prompt = "Проанализируй следующие данные и опиши их в стиле NeuralFloppy:\n" + state.toString();
            if (currentMode == Mode.API) {
                return askAPI(prompt);
            } else if (currentMode == Mode.LOCAL) {
                return askLocal(prompt);
            }
        } catch (Exception e) {
            System.err.println("[GameAPI] Ошибка анализа LLM: " + e.getMessage());
        }
        return "LLM analysis not available";
    }
    // ================== ЭПИЗОДЫ ==================

    @Override
    public List<Episode> getEpisodes(String column, int limit) {
        try {
            return ColumnMemory.loadEpisodes(column, limit);
        } catch (Exception e) {
            System.err.println("[CORE] Ошибка getEpisodes: " + e.getMessage());
            return List.of();
        }
    }

    @Override
    public void saveEpisode(String column, Episode episode) {
        try {
            ColumnMemory.saveEpisode(column, episode);
        } catch (Exception e) {
            System.err.println("[CORE] Ошибка saveEpisode: " + e.getMessage());
        }
    }

// ================== ВЕКТОРЫ ==================

    @Override
    public double[] getEmbedding(String text) {
        try {
            java.net.http.HttpClient client = java.net.http.HttpClient.newHttpClient();
            return EmbeddingEngine.getEmbedding(client, text);
        } catch (Exception e) {
            System.err.println("[CORE] Ошибка getEmbedding: " + e.getMessage());
            return new double[0];
        }
    }

    @Override
    public List<VecMatch> searchByVector(double[] queryVec, String column, int topK) {
        List<VecMatch> result = new ArrayList<>();
        try {
            if (!VecEngine.isAvailable()) return result;
            String tableName = column == null ? "vec_items" : "vec_items_" + column;
            List<Integer> ids = VecEngine.search(tableName, queryVec, topK);
            for (int id : ids) {
                result.add(new VecMatch(id, 0.0, Map.of()));
            }
        } catch (Exception e) {
            System.err.println("[CORE] Ошибка searchByVector: " + e.getMessage());
        }
        return result;
    }

    @Override
    public void saveVector(String column, double[] vec, Map<String, Object> metadata) {
        try {
            if (!VecEngine.isAvailable()) return;
            String tableName = column == null ? "vec_items" : "vec_items_" + column;
            int id = (int) (System.currentTimeMillis() % Integer.MAX_VALUE);
            VecEngine.insert(tableName, id, vec);
        } catch (Exception e) {
            System.err.println("[CORE] Ошибка saveVector: " + e.getMessage());
        }
    }


// ================== КОЛОНКИ ==================

    @Override
    public List<String> listColumns() {
        List<String> result = new ArrayList<>();
        try (var files = Files.list(Path.of("."))) {
            files.filter(p -> p.getFileName().toString().startsWith("chat_"))
                    .filter(p -> p.getFileName().toString().endsWith(".ndjson"))
                    .forEach(p -> {
                        String name = p.getFileName().toString()
                                .replace("chat_", "")
                                .replace(".ndjson", "");
                        result.add(name);
                    });
        } catch (Exception e) {
            System.err.println("[CORE] Ошибка listColumns: " + e.getMessage());
        }
        return result;
    }

    @Override
    public void createColumn(String name) {
        try {
            Path path = Path.of("chat_" + name + ".ndjson");
            if (!Files.exists(path)) {
                Files.createFile(path);
                System.out.println("[CORE] Создана колонка: " + name);
            }
        } catch (Exception e) {
            System.err.println("[CORE] Ошибка createColumn: " + e.getMessage());
        }
    }

    @Override
    public void clearColumn(String name) {
        try {
            Path path = Path.of("chat_" + name + ".ndjson");
            if (Files.exists(path)) {
                Files.delete(path);
                System.out.println("[CORE] Колонка очищена: " + name);
            }
        } catch (Exception e) {
            System.err.println("[CORE] Ошибка clearColumn: " + e.getMessage());
        }
    }

    public BufferedReader getReader() {
        return reader;
    }

    public Map<String, List<Integer>> getWordIndex() {
        return wordIndex;
    }

    public void setWordIndex(Map<String, List<Integer>> wordIndex) {
        this.wordIndex = wordIndex;
    }

    public void setMessages(List<Message> messages) {
        this.messages = messages;
    }

    public void setReader(BufferedReader reader) {
        this.reader = reader;
    }

    public Gson getGSON() {
        return GSON;
    }

    public String getOLLAMA_URL() {
        return OLLAMA_URL;
    }

    public void setMaxTokens(int maxTokens) {
        this.maxTokens = maxTokens;
    }

    public void setTemperature(double temperature) {
        this.temperature = temperature;
    }

    public String getAPI_KEY() {
        return API_KEY;
    }

    public void setAPI_KEY(String API_KEY) {
        this.API_KEY = API_KEY;
    }

    public String getARCHIVE_DIR() {
        return ARCHIVE_DIR;
    }

    public String getNDJSON_FILE() {
        return NDJSON_FILE;
    }

    public String getPERSONA_FILE() {
        return PERSONA_FILE;
    }

    public NeuralFloppyCore getCoreInstance() {
        return coreInstance;
    }

    public void setCoreInstance(NeuralFloppyCore coreInstance) {
        this.coreInstance = coreInstance;
    }

    public String getCurrentPersona() {
        return currentPersona;
    }

    public void setCurrentPersona(String currentPersona) {
        this.currentPersona = currentPersona;
    }

    public void setCurrentMode(Mode currentMode) {
        this.currentMode = currentMode;
    }

    public void setCurrentModel(String currentModel) {
        this.currentModel = currentModel;
    }

    public boolean isAutoSave() {
        return autoSave;
    }

    public void setAutoSave(boolean autoSave) {
        this.autoSave = autoSave;
    }

    public boolean isStreaming() {
        return streaming;
    }

    public void setStreaming(boolean streaming) {
        this.streaming = streaming;
    }

    public void setGameModeEnabled(boolean gameModeEnabled) {
        this.gameModeEnabled = gameModeEnabled;
    }

    public void setDefaultColumn(String defaultColumn) {
        this.defaultColumn = defaultColumn;
    }

    public boolean isSilentMode() {
        return silentMode;
    }

    public void setSilentMode(boolean silentMode) {
        this.silentMode = silentMode;
    }

    public boolean isCompressEnabled() {
        return compressEnabled;
    }

    public void setCompressEnabled(boolean compressEnabled) {
        this.compressEnabled = compressEnabled;
    }

    public boolean isDynamicContext() {
        return dynamicContext;
    }

    public void setDynamicContext(boolean dynamicContext) {
        this.dynamicContext = dynamicContext;
    }

    public int getContextSize() {
        return contextSize;
    }

    public void setContextSize(int contextSize) {
        this.contextSize = contextSize;
    }

    public boolean isThinkingEnabled() {
        return thinkingEnabled;
    }

    public void setThinkingEnabled(boolean thinkingEnabled) {
        this.thinkingEnabled = thinkingEnabled;
    }

    public boolean isWebSearchEnabled() {
        return webSearchEnabled;
    }

    public void setWebSearchEnabled(boolean webSearchEnabled) {
        this.webSearchEnabled = webSearchEnabled;
    }

    public boolean isEmbedEnabled() {
        return embedEnabled;
    }

    public void setEmbedEnabled(boolean embedEnabled) {
        this.embedEnabled = embedEnabled;
    }

    public int getEmbedAutoThreshold() {
        return embedAutoThreshold;
    }

    public void setEmbedAutoThreshold(int embedAutoThreshold) {
        this.embedAutoThreshold = embedAutoThreshold;
    }

    public int getEmbedNewCount() {
        return embedNewCount;
    }

    public void setEmbedNewCount(int embedNewCount) {
        this.embedNewCount = embedNewCount;
    }

    public boolean isEmbedBuildInProgress() {
        return embedBuildInProgress;
    }

    public void setEmbedBuildInProgress(boolean embedBuildInProgress) {
        this.embedBuildInProgress = embedBuildInProgress;
    }

    public int getPersonaAutoThreshold() {
        return personaAutoThreshold;
    }

    public void setPersonaAutoThreshold(int personaAutoThreshold) {
        this.personaAutoThreshold = personaAutoThreshold;
    }

    public int getPersonaNewCount() {
        return personaNewCount;
    }

    public void setPersonaNewCount(int personaNewCount) {
        this.personaNewCount = personaNewCount;
    }

    public int getMemoryAutoThreshold() {
        return memoryAutoThreshold;
    }

    public void setMemoryAutoThreshold(int memoryAutoThreshold) {
        this.memoryAutoThreshold = memoryAutoThreshold;
    }

    public ModuleContext getModuleContext() {
        return moduleContext;
    }

    public void setModuleContext(ModuleContext moduleContext) {
        this.moduleContext = moduleContext;
    }

    public int getMemoryNewCount() {
        return memoryNewCount;
    }

    public void setMemoryNewCount(int memoryNewCount) {
        this.memoryNewCount = memoryNewCount;
    }

    public int getNumCtx() {
        return numCtx;
    }

    public void setNumCtx(int numCtx) {
        this.numCtx = numCtx;
    }

    public int getWarm_tokens() {
        return warm_tokens;
    }

    public void setWarm_tokens(int warm_tokens) {
        this.warm_tokens = warm_tokens;
    }

    public String getSearchEngine() {
        return searchEngine;
    }

    public void setSearchEngine(String searchEngine) {
        this.searchEngine = searchEngine;
    }

    public Map<String, Map<String, Object>> getRegistry() {
        return registry;
    }

    public StorageManager getStorageManager() {
        return storageManager;
    }
}