//package com.justman444.neuralfloppy.command;
//
//import com.justman444.neuralfloppy.controller.WebServer;
//import com.justman444.neuralfloppy.tool.NeuralFloppyTool2_0_DT_snapchot2;
//
//import java.io.IOException;
//import java.nio.file.Files;
//import java.nio.file.Path;
//
//public class VisualCommandHandler {
//    public static void themesExecute(String[] parts) {
//        {
//            Path themesDir = Path.of("themes");
//            if (!Files.exists(themesDir)) {
//                System.out.println("Папка themes/ не найдена.");
//                return;
//            }
//            System.out.println("Доступные темы:");
//            try (var dirs = Files.list(themesDir)) {
//                dirs.filter(Files::isDirectory)
//                        .map(p -> "  - " + p.getFileName().toString())
//                        .forEach(System.out::println);
//            } catch (Exception e) {
//                System.out.println("Ошибка при чтении папки themes: " + e.getMessage());
//                case ":theme" -> {
//                    if (parts.length < 2) {
//                        System.out.println("Используй: :theme <имя> [css|html|js|all|уровень]");
//                        System.out.println("Примеры:");
//                        System.out.println("  :theme deepseek 3       - применить всё (CSS+HTML+JS)");
//                        System.out.println("  :theme deepseek css     - только CSS");
//                        System.out.println("  :theme deepseek html    - только HTML");
//                        System.out.println("  :theme deepseek js      - только JS");
//                        System.out.println("  :theme deepseek css+html - CSS и HTML");
//                        System.out.println("  :theme off              - сбросить всё");
//                        return;
//                    }
//
//                    String themeName = parts[1];
//                    if (themeName.equalsIgnoreCase("off")) {
//                        WebServer.ChatHandler.currentCssTheme = null;
//                        WebServer.ChatHandler.currentHtmlTheme = null;
//                        WebServer.ChatHandler.currentJsTheme = null;
//                        WebServer.ChatHandler.themeLevel = 0;
//                        System.out.println("Тема сброшена. Стандартный стиль применён.");
//                        return;
//                    }
//
//                    Path themeDir = Path.of("themes/" + themeName);
//                    if (!Files.exists(themeDir)) {
//                        System.out.println("Тема не найдена: " + themeDir);
//                        return;
//                    }
//
//                    // Определяем, что применять
//                    boolean applyCss = false;
//                    boolean applyHtml = false;
//                    boolean applyJs = false;
//
//                    if (parts.length >= 3) {
//                        String mode = parts[2].toLowerCase();
//                        switch (mode) {
//                            case "css":
//                                applyCss = true;
//                                break;
//                            case "html":
//                                applyHtml = true;
//                                break;
//                            case "js":
//                                applyJs = true;
//                                break;
//                            case "all":
//                                applyCss = applyHtml = applyJs = true;
//                                break;
//                            default:
//                                // пытаемся распарсить как число (старый уровень)
//                                try {
//                                    int level = Integer.parseInt(mode);
//                                    if (level < 1 || level > 3) throw new NumberFormatException();
//                                    applyCss = true;
//                                    applyHtml = (level >= 2);
//                                    applyJs = (level >= 3);
//                                } catch (NumberFormatException er) {
//                                    // может, это комбинация типа css+html
//                                    if (mode.contains("css")) applyCss = true;
//                                    if (mode.contains("html")) applyHtml = true;
//                                    if (mode.contains("js")) applyJs = true;
//                                    if (!applyCss && !applyHtml && !applyJs) {
//                                        System.out.println("Неверный режим. Используй: css, html, js, all, или уровень 1-3.");
//                                        return;
//                                    }
//                                }
//                        }
//                    } else {
//                        // без аргументов: спрашиваем
//                        System.out.println("Тема '" + themeName + "' найдена. Что применить?");
//                        System.out.println("  css   - Только цвета и анимации");
//                        System.out.println("  html  - Только структуру");
//                        System.out.println("  js    - Только скрипты");
//                        System.out.println("  all   - Всё вместе");
//                        System.out.print("Введи (css/html/js/all): ");
//                       // String choice = NeuralFloppyTool2_0_DT_snapchot2.getReader().readLine().trim().toLowerCase();
//                        switch (choice) {
//                            case "css":
//                                applyCss = true;
//                                break;
//                            case "html":
//                                applyHtml = true;
//                                break;
//                            case "js":
//                                applyJs = true;
//                                break;
//                            case "all":
//                                applyCss = applyHtml = applyJs = true;
//                                break;
//                            default:
//                                System.out.println("Неверный ввод. Применяю только CSS.");
//                                applyCss = true;
//                        }
//                    }
//
//                    // Применяем выбранные части
//                    if (applyCss) WebServer.ChatHandler.currentCssTheme = themeName;
//                    if (applyHtml) WebServer.ChatHandler.currentHtmlTheme = themeName;
//                    if (applyJs) WebServer.ChatHandler.currentJsTheme = themeName;
//
//                    // Определяем итоговый уровень для отображения
//                    if (applyCss && applyHtml && applyJs) WebServer.ChatHandler.themeLevel = 3;
//                    else if (applyCss && applyHtml) WebServer.ChatHandler.themeLevel = 2;
//                    else if (applyCss) WebServer.ChatHandler.themeLevel = 1;
//                    else WebServer.ChatHandler.themeLevel = 0; // например, только js
//
//                    System.out.println("Применены части темы '" + themeName + "': " +
//                            (applyCss ? "CSS " : "") +
//                            (applyHtml ? "HTML " : "") +
//                            (applyJs ? "JS " : "") +
//                            ". Открой http://localhost:8080");
//                }
//            }
//        }
//    }
//}
