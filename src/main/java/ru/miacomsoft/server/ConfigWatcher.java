package ru.miacomsoft.server;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.function.Consumer;

/**
 * ConfigWatcher — polling-наблюдатель за config.json.
 *
 * Зачем polling, а не WatchService:
 *   • WatchService на некоторых ФС/ОС не доставляет события (например,
 *     при atomic-move: файл переименовывается — ключ watch может
 *     «потеряться»);
 *   • polling по mtime+size проще и надёжнее для одного файла,
 *     который меняется редко (перезапись через редактор).
 *
 * Интервал опроса — 1 секунда. При обнаружении изменения
 * (изменился mtime или размер) — вызывает callback.onChange().
 *
 * Debounce: несколько изменений подряд в пределах 500 мс
 * считаются одним (защита от «промежуточных» сохранений
 * в редакторе, когда файл ещё не досохранён целиком).
 */
public class ConfigWatcher {

    private static final long POLL_INTERVAL_MS = 1000L;
    private static final long DEBOUNCE_MS      = 500L;

    public interface Listener {
        void onChange(Path configPath);
    }

    private final Path configPath;
    private final Listener listener;
    private Thread thread;
    private volatile boolean running = false;

    private FileTime lastMod;
    private long     lastSize = -1L;

    public ConfigWatcher(Path configPath, Listener listener) {
        this.configPath = configPath;
        this.listener = listener;
    }

    public void start() {
        if (running) return;
        running = true;

        // Снимок текущего состояния
        try {
            if (Files.exists(configPath)) {
                lastMod  = Files.getLastModifiedTime(configPath);
                lastSize = Files.size(configPath);
            }
        } catch (IOException ignored) {}

        thread = new Thread(this::loop, "ConfigWatcher");
        thread.setDaemon(true);
        thread.start();
    }

    public void stop() {
        running = false;
        if (thread != null) thread.interrupt();
    }

    private void loop() {
        long pendingAt = 0L;

        while (running) {
            try {
                Thread.sleep(POLL_INTERVAL_MS);
            } catch (InterruptedException ie) {
                return;
            }

            if (!Files.exists(configPath)) continue;

            FileTime mod;
            long size;
            try {
                mod  = Files.getLastModifiedTime(configPath);
                size = Files.size(configPath);
            } catch (IOException e) {
                continue;
            }

            boolean changed = (lastMod == null || !lastMod.equals(mod))
                    || (size != lastSize);

            if (changed) {
                lastMod  = mod;
                lastSize = size;

                // Debounce: откладываем вызов, если ещё идут правки
                pendingAt = System.currentTimeMillis();
                continue;
            }

            if (pendingAt > 0 && System.currentTimeMillis() - pendingAt >= DEBOUNCE_MS) {
                pendingAt = 0L;
                try {
                    listener.onChange(configPath);
                } catch (Exception e) {
                    System.err.println("[ConfigWatcher] onChange failed: " + e.getMessage());
                    e.printStackTrace();
                }
            }
        }
    }
}