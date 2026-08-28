package cryotheatre.core;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

public final class EngineLog {
    private static final int MAX_LINES = 64;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final ArrayDeque<String> lines = new ArrayDeque<>();

    public void passed(String message) {
        add("PASSED", message);
    }

    public void warn(String message) {
        add("WARN", message);
    }

    public void error(String message) {
        add("ERROR", message);
    }

    private void add(String level, String message) {
        synchronized (lines) {
            if (lines.size() >= MAX_LINES) {
                lines.removeFirst();
            }
            lines.addLast((level.equals("ERROR") ? "[ERROR] " : level.equals("PASSED") ? "[PASSED]" : "[WARN]   ") + LocalTime.now().format(TIME) + " " + message);
        }
    }

    public List<String> lines() {
        synchronized (lines) {
            return new ArrayList<>(lines);
        }
    }
}
