package com.justman444.neuralfloppy.command;

import com.justman444.neuralfloppy.tool.NeuralFloppyTool2_0_DT_snapchot2;

public class MiniToolsCommandHandler {
    public static void clearConsoleExecute(String[] parts) {
        if (parts.length > 1 && parts[1].equalsIgnoreCase("session")) {
            NeuralFloppyTool2_0_DT_snapchot2.getMessages().clear();
            NeuralFloppyTool2_0_DT_snapchot2.getWordIndex().clear();
            System.out.println("Сессия сброшена. Память на диске не тронута.");
        } else {
            // Очистка консоли (Windows / Unix)
            try {
                if (System.getProperty("os.name").toLowerCase().contains("win")) {
                    new ProcessBuilder("cmd", "/c", "cls").inheritIO().start().waitFor();
                } else {
                    System.out.print("\033[H\033[2J");
                    System.out.flush();
                }
            } catch (Exception e) {
                System.out.println("Не удалось очистить экран: " + e.getMessage());
            }
        }
    }
}
