package com.justman444.neuralfloppy.tool;

import com.justman444.neuralfloppy.HelloModule;
import com.justman444.neuralfloppy.config.ConfigManager;
import com.justman444.neuralfloppy.controller.GameAPI;
import com.justman444.neuralfloppy.engine.AskEngine;
import com.justman444.neuralfloppy.engine.EmbeddingEngine;
import com.justman444.neuralfloppy.memory.cold.MemoryManager;
import com.justman444.neuralfloppy.memory.verycold.DatabaseManager;
import com.justman444.neuralfloppy.module.ModuleLoader;
import com.justman444.neuralfloppy.module.system.MainModuleSystem;
import com.justman444.neuralfloppy.vector.VecEngine;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;

public class Main {
    private NeuralFloppyCore core;

    public static void main(String[] args) throws Exception {
        Main main = new Main();
        main.run();
    }

    public void run() throws Exception {
        NeuralFloppyTool2_0_DT_snapchot2 tool = new NeuralFloppyTool2_0_DT_snapchot2();
        core = tool;

        tool.ensureDirectoriesAndFiles();
        ModuleLoader.loadAll(Path.of("modules"));
        ConfigManager.load();
        tool.setAPI_KEY(ConfigManager.apiKey);

        ModuleLoader.register(new HelloModule());
        DatabaseManager.initDatabase();
        DatabaseManager.initFts5();
        DatabaseManager.backfillFts5();
        VecEngine.init();
        if (VecEngine.isAvailable()) {
            new EmbeddingEngine.getEmbeddingDimension();
            VecEngine.rebuildTable(tool.new EmbeddingEngine().getEmbeddingDimension());
        }

        try {
            List<String[]> dbMessages = DatabaseManager.loadMessagesFromDb();
            if (!dbMessages.isEmpty()) {
                tool.getMessages().clear();
                tool.getWordIndex().clear();
                for (String[] m : dbMessages) {
                    NeuralFloppyTool2_0_DT_snapchot2.Message msg = tool.new Message(m[0], m[1], Long.parseLong(m[2]));
                    tool.getMessages().add(msg);
                    tool.addToIndex(msg, tool.getMessages().size() - 1);
                }
                System.out.println("Загружено из базы: " + tool.getMessages().size() + " сообщений.");
            } else {
                tool.buildIndex();
                for (NeuralFloppyTool2_0_DT_snapchot2.Message m : tool.getMessages()) {
                    DatabaseManager.saveMessageToDb(m.role, m.content, m.ts);
                }
                System.out.println("Загружено из NDJSON и мигрировано в базу: " + tool.getMessages().size());
            }
        } catch (SQLException e) {
            System.out.println("Ошибка базы: " + e.getMessage());
            tool.buildIndex();
        }
        try {
            tool.new EmbeddingEngine().load();
            System.out.println("Эмбеддинги загружены из SQLite: " + tool.new EmbeddingEngine().vectors.size() + " векторов.");
        } catch (Exception e) {
            System.out.println("Ошибка загрузки эмбеддингов из базы: " + e.getMessage());
            if (Files.exists(Path.of("data/embeddings.json"))) {
                System.out.println("Пробуем загрузить из embeddings.json...");
                try {
                } catch (Exception ex) { }
            }
        }
        tool.ensureOllamaInstalled();
        tool.ensureOllamaRunning();
        tool.setCurrentPersona(Files.readString(Path.of(tool.getPERSONA_FILE())));
        tool.ensureEmbeddingModel();
        if (Files.exists(Path.of("data/embeddings.json"))) {
            tool.new EmbeddingEngine().load();
            System.out.println("Эмбеддинги загружены: " + tool.new EmbeddingEngine().vectors.size() + " векторов.");
        }
        tool.setCoreInstance(tool);
        AskEngine.setCore(tool.getCoreInstance());
        GameAPI.setCore(tool.getCoreInstance());
        tool.setModuleContext(new MainModuleSystem(tool.getCoreInstance(),"core"));
        System.out.println("NeuralFloppy TOOL V1.9.3/*. " + tool.getMessages().size() + " сообщений в индексе.");
        System.out.println("Режим: " + tool.getCurrentMode() + " | Модель: " + tool.getCurrentModel() + " | Автосохранение: " + (tool.isAutoSave() ? "вкл" : "выкл") + " | Стриминг: " + (tool.isStreaming() ? "вкл" : "выкл"));
        System.out.println("Введи :help для списка команд.\n");

        tool.setReader(new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8)));

        while (true) {
            System.out.print("Ты: ");
            String q = tool.getReader().readLine();
            if (q == null || q.isBlank()) continue;
            if (!tool.isValidInput(q)) {
                System.out.println("ИИ:Кодировка сломана");
                continue;
            }

            if (q.startsWith(":")) {
                tool.handleCommand(q);
                continue;
            }

            NeuralFloppyTool2_0_DT_snapchot2.Message userMsg = tool.new Message("USER", q, Instant.now().getEpochSecond());
            tool.getMessages().add(userMsg);
            if (tool.isAutoSave()) tool.appendToNdjson(userMsg);
            try {
                DatabaseManager.saveMessageToDb(userMsg.role, userMsg.content, userMsg.ts);
            } catch (Exception e) {
                System.out.println("Ошибка записи в БД: " + e.getMessage());
            }
            tool.addToIndex(userMsg, tool.getMessages().size() - 1);
            if (tool.isSilentMode()) {
                System.out.println("[SILENT] Сообщение записано.");
                continue;
            }

            String answer = "";
            System.out.print("\nИИ: ");
            AskEngine.AskRequest request = new AskEngine.AskRequest();

            switch (tool.getCurrentMode()) {
                case API -> answer = tool.isStreaming() ? tool.askAPIStreaming(q) : tool.askApibutAskEngine(q, AskEngine.Mode.API);
                case LOCAL -> answer = tool.isStreaming() ? tool.askLocalStreaming(q) : tool.askLocal(q);
                case MANUAL -> {
                    String prompt = tool.buildPrompt(q);
                    System.out.println("\n===== СКОПИРУЙ ЭТО В МОДЕЛЬ =====");
                    System.out.println(prompt);
                    System.out.println("=================================");
                    System.out.print("Вставь ответ модели: ");
                    answer = tool.getReader().readLine();
                }
            }

            if (!answer.isBlank()) {
                NeuralFloppyTool2_0_DT_snapchot2.Message assistantMsg = tool.new Message("ASSISTANT", answer, Instant.now().getEpochSecond());
                tool.getMessages().add(assistantMsg);
                if (tool.isAutoSave()) tool.appendToNdjson(assistantMsg);
                try {
                    DatabaseManager.saveMessageToDb(assistantMsg.role, assistantMsg.content, assistantMsg.ts);
                } catch (Exception e) {
                    System.out.println("Ошибка записи в БД: " + e.getMessage());
                }
                tool.addToIndex(assistantMsg, tool.getMessages().size() - 1);
            }
            if (tool.isAutoSave() && tool.getEmbedAutoThreshold() > 0) {
                tool.setEmbedNewCount(tool.getEmbedNewCount() + 1);
                if (tool.getEmbedNewCount() >= tool.getEmbedAutoThreshold()) {
                    System.out.println("[Авто-embed] Перестраиваю эмбеддинги...");
                    tool.new EmbeddingEngine().build();
                    tool.setEmbedNewCount(0);
                }
            }
            if (tool.getPersonaAutoThreshold() > 0) {
                tool.setPersonaNewCount(tool.getPersonaNewCount() + 1);
                if (tool.getPersonaNewCount() >= tool.getPersonaAutoThreshold()) {
                    System.out.println("[Авто-persona] Генерирую новую персону...");
                    String newPersona = tool.autoPersona();
                    if (!newPersona.isBlank()) {
                        Files.createDirectories(Path.of(tool.getARCHIVE_DIR()));
                        Files.writeString(Path.of(tool.getARCHIVE_DIR(), "persona_backup_" + Instant.now().toString().replace(":", "-") + ".txt"), tool.getCurrentPersona());
                        Files.writeString(Path.of(tool.getPERSONA_FILE()), newPersona);
                        tool.setCurrentPersona(newPersona);
                        System.out.println("Персона обновлена автоматически.");
                    }
                    tool.setPersonaNewCount(0);
                }
            }
            if (tool.getMemoryAutoThreshold() > 0) {
                tool.setMemoryNewCount(tool.getMemoryNewCount() + 1);
                if (tool.getMemoryNewCount() >= tool.getMemoryAutoThreshold()) {
                    System.out.println("[Авто-память] Сжимаю...");
                    if (tool.getMessages().size() >= 2) {
                        Thread thread = new Thread(() -> {
                            int count = Math.min(10, tool.getMessages().size());
                            List<NeuralFloppyTool2_0_DT_snapchot2.Message> recent = tool.getMessages().subList(tool.getMessages().size() - count, tool.getMessages().size());
                            StringBuilder history = new StringBuilder();
                            for (NeuralFloppyTool2_0_DT_snapchot2.Message m : recent) {
                                history.append(m.role).append(": ").append(m.content).append("\n");
                            }
                            String compressPrompt = "Сожми следующий диалог в 3-5 предложений, сохранив суть, ключевые решения и код:\n" + history.toString();
                            try {
                                String compressed = "";
                                if (tool.getCurrentMode() == NeuralFloppyTool2_0_DT_snapchot2.Mode.API) compressed = tool.askAPI(compressPrompt);
                                else if (tool.getCurrentMode() == NeuralFloppyTool2_0_DT_snapchot2.Mode.LOCAL) compressed = tool.askLocal(compressPrompt);
                                if (!compressed.isBlank() && !compressed.contains("Ошибка")) {
                                    HttpClient client = HttpClient.newHttpClient();
                                    double[] vec = tool.new EmbeddingEngine().getEmbedding(client, compressed);
                                    MemoryManager.addCompressed(compressed, vec);
                                    System.out.println("Сжатый фрагмент сохранён.");
                                }
                            } catch (Exception e) { System.out.println("Ошибка сжатия: " + e.getMessage()); }
                        });
                        thread.setDaemon(true);
                        thread.start();
                    }
                    tool.setMemoryNewCount(0);
                }
            }
            System.out.println();
        }
    }
}