package com.plsqldb.cli;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Launcher for PLSQLDB.
 *
 * Usage:
 *   --cli [dataDir]                 Start interactive REPL (default)
 *   --gui [dataDir]                 Start Swing GUI
 *   --web [--port N] [--data DIR]   Start REST API + web UI
 */
public final class Main {

    public static void main(String[] args) throws Exception {
        List<String> list = new ArrayList<>(Arrays.asList(args));
        String mode = "cli";

        if (!list.isEmpty()) {
            String first = list.get(0).toLowerCase();
            if (first.equals("--gui") || first.equals("gui")) {
                mode = "gui";
                list.remove(0);
            } else if (first.equals("--web") || first.equals("web")) {
                mode = "web";
                list.remove(0);
            } else if (first.equals("--cli") || first.equals("cli") || first.equals("repl")) {
                mode = "cli";
                list.remove(0);
            } else if (first.equals("--help") || first.equals("-h") || first.equals("help")) {
                printHelp();
                return;
            }
        }

        String[] remaining = list.toArray(new String[0]);
        switch (mode) {
            case "gui" -> GuiApp.main(remaining);
            case "web" -> WebApp.main(remaining);
            case "cli" -> Repl.main(remaining);
            default -> {
                printHelp();
                throw new IllegalArgumentException("Unknown mode: " + mode);
            }
        }
    }

    private static void printHelp() {
        System.out.println("PLSQLDB launcher");
        System.out.println("Usage:");
        System.out.println("  java -cp target/classes com.plsqldb.cli.Main [mode] [options]");
        System.out.println();
        System.out.println("Modes:");
        System.out.println("  --cli, cli, repl        Start interactive REPL (default)");
        System.out.println("  --gui, gui              Start Swing GUI");
        System.out.println("  --web, web              Start REST API + HTML web UI");
        System.out.println();
        System.out.println("Examples:");
        System.out.println("  --cli");
        System.out.println("  --gui .plsqldb-data");
        System.out.println("  --web --port 8080 --data .plsqldb-data");
    }
}
