package com.justman444.neuralfloppy.controller;

import com.justman444.neuralfloppy.tool.NeuralFloppyCore;
import com.google.gson.*;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * GameAPI v2.0 — Игровой мозжечок NeuralFloppy.
 * Полностью переработан для быстрых, детерминированных ответов на основе траекторий.
 * LLM используется только для формата 'chat'.
 */
public class GameAPI {

    private static final Gson GSON = new Gson();

    private static NeuralFloppyCore core;

    public static void setCore(NeuralFloppyCore c) {
        core = c;
    }



    //---Валидация---
    private static final Pattern valid = Pattern.compile(
            "[\\p{L}_][\\p{L}\\p{N}_]{0,63}"
    );

    private static final Set<String> ValidFormat =
            Set.of("observer", "looker", "action-only", "detailed", "smart-action","chat","custom","command");
    private static final Set<String> VALID_TYPE =
            Set.of("q-agent","classic");



    // -------------------------- ОБРАБОТЧИКИ --------------------------

    public static class GameHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            handleRequest(exchange, false);
        }
    }

    public static class FullControlHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            handleRequest(exchange, true);
        }
    }

    // -------------------------- ОСНОВНАЯ ЛОГИКА --------------------------

    private static void handleRequest(HttpExchange exchange, boolean fullControl) throws IOException {
        // 1. Проверка активации
        if (!core.isGameModeEnabled()) {
            sendError(exchange, 403, "Game API is not active. Use :mode programmers to enable.");
            return;
        }

        // 2. Чтение тела запроса
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        JsonObject requestJson;
        try {
            requestJson = JsonParser.parseString(body).getAsJsonObject();
        } catch (Exception e) {
            sendError(exchange, 400, "Invalid JSON format.");
            return;
        }
        try {


            // 3. Извлечение полей
            String column = requestJson.has("column") ? requestJson.get("column").getAsString() : core.getDefaultColumn();
            String format = requestJson.has("format") ? requestJson.get("format").getAsString() : null;
            JsonElement stateNV = requestJson.get("state");
            JsonElement rewardNV = requestJson.get("reward");
            String query = requestJson.has("query") ? requestJson.get("query").getAsString() : null;
            JsonElement typer = requestJson.get("type");
            String type = "classic";
            if(typer != null) {
                if (!typer.isJsonPrimitive() || !typer.getAsJsonPrimitive().isString()) {
                    sendError(exchange, 400, "Type must be a string");
                    return;
                }
                type = typer.getAsString();
                if (!VALID_TYPE.contains((type.toLowerCase(Locale.ROOT)))) {
                    sendError(exchange, 400, "Unknown type: " + type);
                    return;
                }
            }
            if (column == null || column.isBlank()) {
                sendError(exchange, 400, "Column is required.");
                return;
            }
            if(!valid.matcher(column).matches()) {
                sendError(exchange,400,"Invalid column name.");
                return;
            }
            if (format == null || format.isBlank()) {
                sendError(exchange, 400, "Format is required.");
                return;
            }
            if (!ValidFormat.contains(format.toLowerCase(Locale.ROOT))) {
                sendError(exchange, 400, "Unknown format: " + format);
                return;
            }
            if (type.equalsIgnoreCase("q-agent")) {
                if (stateNV == null || !stateNV.isJsonObject()) {
                    sendError(exchange, 400, "Field 'state' required in q-agent type");
                    return;
                }
                if (rewardNV != null && !rewardNV.isJsonNull()) {
                    if (!rewardNV.isJsonPrimitive() || !rewardNV.getAsJsonPrimitive().isNumber()) {
                        sendError(exchange, 400, "Field 'reward' must be a number if provided.");
                        return;
                    }
                }
                if (!"observer".equalsIgnoreCase(format)) {
                    if (query == null) {
                        sendError(exchange, 400, "Field 'query' required in q-agent type");
                        return;
                    }
                    if (query.isBlank() || query.length() >= 100000) {
                        sendError(exchange, 400, "Field 'query' is too long or not a string");
                        return;
                    }
                }
            }
            else {
                if (stateNV == null || !stateNV.isJsonObject()) {
                    sendError(exchange, 400, "Field 'state' must be a JSON object.");
                    return;
                }
                if (rewardNV != null && !rewardNV.isJsonNull()) {
                    if (!rewardNV.isJsonPrimitive() || !rewardNV.getAsJsonPrimitive().isNumber()) {
                        sendError(exchange, 400, "Field 'reward' must be a Double or int.");
                        return;
                    }
                }
                if (!"observer".equalsIgnoreCase(format)) {

                    if (query != null) {
                        if (query != null && (query.isBlank() || query.length() >= 100_000)) {
                            sendError(exchange, 400, "Field 'query' is too long or not a string");
                            return;
                        }
                    }
                }
            }



        // 5. Обработка команд (только для full-control)
// 5. Обработка команд (только для full-control)
        if (fullControl && requestJson.has("commands")) {
            try {
                JsonElement d = requestJson.get("commands");
                if(!d.isJsonArray()) {
                    sendError(exchange,400,"Field 'commands' must be an array of strings.");
                    return;
                }
                JsonArray commands = d.getAsJsonArray();
                for (JsonElement cmdElement : commands) {
                    String cmd = cmdElement.getAsString();
                    if (cmd == null || cmd.isBlank()) continue;

                    if (!core.executeCommand(cmd)) {
                        sendError(exchange, 403, "Command is not allowed or failed: " + cmd);
                        return;
                    }
                    System.out.println("[API] Выполнена команда: " + cmd);
                }
            } catch (Exception e) {
                sendError(exchange, 400, "Invalid commands format: " + e.getMessage());
                return;
            }
        }
        // 6. Обработка формата

        JsonObject responseJson = processFormat(column, format, requestJson,fullControl);
        // 7. Отправка ответа
        byte[] responseBytes = responseJson.toString().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        exchange.sendResponseHeaders(200, responseBytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(responseBytes);
        }
        } catch (Exception e) {
            sendError(exchange,500,"Critical Server Error or Bad request: " + e);
        }
    }

    // -------------------------- ОБРАБОТКА ФОРМАТОВ --------------------------

    private static JsonObject processFormat(String column, String format, JsonObject requestJson,boolean fullControl) {
        JsonObject response = new JsonObject();
        String columnType = requestJson.has("type") ? requestJson.get("type").getAsString() : "classic";

        try {
            if ("q-agent".equals(columnType)) {
                // Режим быстрого, детерминированного поиска без LLM
                switch (format) {
//                    case "observer":
//                        core.saveToColumn(column, requestJson.toString(), "observer");
//                        try {
//                            SuperFastEngine.observe(column, requestJson);
//                        } catch (Exception e) {
//                            System.err.println("[GameAPI] observe error: " + e.getMessage());
//                        }
//                        response.addProperty("status", "recorded");
//                        break;
                    case "action-only":
                    case "detailed":
                    case "smart-action":
//                    case "custom":
//                        response = SuperFastEngine.query(column, requestJson);
                        break;
                    case "chat":
                        String llmAnswer = core.askLLM(requestJson.get("query").getAsString(), requestJson, column);
                        response.addProperty("message", llmAnswer);
                        break;
                    case "command":
                        if (!fullControl) {
                            response.addProperty("error", "Command format only available on /api/full-control");
                            break;
                        }
                        if (!requestJson.has("command")) {
                            response.addProperty("error", "Field 'command' is required");
                            break;
                        }
                        String cmd = requestJson.get("command").getAsString();
                        String result = core.executeCommandWithResult(cmd);
                        response.addProperty("result", result);
                        break;
                    default:
                        sendError(null, 400, "Unknown format: " + format);
                        break;
                }
            } else {
                // Классический режим с LLM (твоя старая добрая логика)
                switch (format) {
                    case "observer":
                        core.saveToColumn(column, requestJson.toString(), "observer");
                        response.addProperty("status", "recorded");
                        break;
                    case "looker":
                        String llmAnalysis = core.analyzeWithLLM(requestJson.get("query").getAsString(), requestJson);
                        core.saveToColumn(column, llmAnalysis, "looker");
                        response.addProperty("status", "recorded");
                        break;
                    case "command":
                        if (!fullControl) {
                            response.addProperty("error", "Command format only available on /api/full-control");
                            break;
                        }
                        if (!requestJson.has("command")) {
                            response.addProperty("error", "Field 'command' is required");
                            break;
                        }
                        String cmd = requestJson.get("command").getAsString();
                        String result = core.executeCommandWithResult(cmd);
                        response.addProperty("result", result);
                        break;
                    default:
                        String llmAnswer = core.askLLM(requestJson.get("query").getAsString(), requestJson, column);
                        core.saveToColumn(column, llmAnswer, format);
                        response.addProperty("message", llmAnswer);
                        break;
                }
            }
        } catch (Exception e) {
            response = new JsonObject();
            response.addProperty("error", "Internal server error: " + e.getMessage());
        }

        return response;
    }

    // -------------------------- ВСПОМОГАТЕЛЬНЫЕ МЕТОДЫ --------------------------

    private static void sendError(HttpExchange exchange, int code, String message) throws IOException {
        JsonObject error = new JsonObject();
        error.addProperty("error", message);
        byte[] bytes = error.toString().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        exchange.sendResponseHeaders(code, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}