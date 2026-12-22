package ru.miacomsoft.server;

import org.json.JSONObject;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;

/**
 * MISphereService — сервис конвертации dual-fisheye → equirectangular.
 *
 * СИНГЛТОН: доступ через {@link #get()}. Сброс — {@link #reset()}.
 *
 * ЗАДАЧИ:
 *   • mode="single": srcPath → dstPath (один файл)
 *   • mode="batch":  srcDir  → dstDir (рекурсивно, с outputPrefix)
 *
 * ОГРАНИЧЕНИЕ: работают только ЛОКАЛЬНЫЕ share (не remote).
 *
 * ПРОГРЕСС:
 *   • SSE-события через FileServer.broadcastEvent:
 *       misphere-start / misphere-progress / misphere-done.
 *
 * ПОТОКИ:
 *   • ExecutorService (2 потока) — до 2 задач параллельно.
 *   • cancel(taskId) — мягкая отмена между файлами batch.
 */
public class MISphereService {

    private static final String TAG = "MISphereService";
    private static final int PARALLEL_TASKS = 2;

    // ── Синглтон ──

    private static volatile MISphereService sInstance;

    public static synchronized MISphereService get() {
        if (sInstance == null) sInstance = new MISphereService();
        return sInstance;
    }

    public static synchronized void reset() {
        MISphereService inst = sInstance;
        if (inst != null) {
            try { inst.shutdown(); } catch (Exception ignored) {}
            sInstance = null;
        }
    }

    // ══════════════════════════════════════════════════════════════
    //  Task
    // ══════════════════════════════════════════════════════════════

    public static class Task {
        public String id;
        public String mode;

        public String srcPath;
        public String dstPath;

        public String srcDir;
        public String dstDir;
        public String outputPrefix = "";

        public double  fov         = MISphereConverter.DEFAULT_FOV;
        public boolean flipY       = false;
        public int     quality     = MISphereConverter.DEFAULT_QUALITY;
        public boolean checkFormat = true;

        public String  username;
        public boolean isAnonymous;

        public volatile String  status         = "queued";
        public volatile int     filesTotal     = 0;
        public volatile int     filesDone      = 0;
        public volatile int     filesOk        = 0;
        public volatile int     filesSkipped   = 0;
        public volatile int     filesErrors    = 0;
        public volatile String  currentFile    = null;
        public volatile String  error          = null;
        public volatile long    startedAt      = 0;
        public volatile long    finishedAt     = 0;
        public volatile boolean cancelRequested = false;

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("taskId", id);
                o.put("mode", mode);

                if ("single".equals(mode)) {
                    if (srcPath != null) o.put("srcPath", srcPath);
                    if (dstPath != null) o.put("dstPath", dstPath);
                } else if ("batch".equals(mode)) {
                    if (srcDir != null) o.put("srcDir", srcDir);
                    if (dstDir != null) o.put("dstDir", dstDir);
                    o.put("outputPrefix", outputPrefix == null ? "" : outputPrefix);
                }

                o.put("fov", fov);
                o.put("flipY", flipY);
                o.put("quality", quality);
                o.put("checkFormat", checkFormat);

                o.put("status", status);
                o.put("filesTotal", filesTotal);
                o.put("filesDone", filesDone);
                o.put("filesOk", filesOk);
                o.put("filesSkipped", filesSkipped);
                o.put("filesErrors", filesErrors);
                if (currentFile != null) o.put("currentFile", currentFile);
                if (error != null) o.put("error", error);

                o.put("startedAt", startedAt);
                o.put("finishedAt", finishedAt);
                if (filesTotal > 0) {
                    int pct = Math.min(100, (int) (filesDone * 100L / filesTotal));
                    o.put("percent", pct);
                }
            } catch (Exception ignored) {}
            return o;
        }
    }

    private static class SourceFile {
        String relWithinSrc;
        long size;
        VirtualResolver.Resolved src;
    }

    // ══════════════════════════════════════════════════════════════
    //  Поля
    // ══════════════════════════════════════════════════════════════

    private final Map<String, Task> tasks = new ConcurrentHashMap<>();
    private final ExecutorService exec =
            Executors.newFixedThreadPool(PARALLEL_TASKS, r -> {
                Thread t = new Thread(r, "MISphere");
                t.setDaemon(true);
                return t;
            });

    public Task start(Task t) {
        t.id = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        t.status = "queued";
        tasks.put(t.id, t);
        broadcast("misphere-start", t);
        exec.submit(() -> runTask(t));
        return t;
    }

    public Task get(String taskId) { return tasks.get(taskId); }
    public Map<String, Task> list() { return tasks; }

    public boolean cancel(String taskId) {
        Task t = tasks.get(taskId);
        if (t == null) return false;
        t.cancelRequested = true;
        return true;
    }

    public void shutdown() {
        exec.shutdownNow();
        tasks.clear();
    }

    // ══════════════════════════════════════════════════════════════
    //  runTask
    // ══════════════════════════════════════════════════════════════

    private void runTask(Task t) {
        t.status = "running";
        t.startedAt = System.currentTimeMillis();
        broadcast("misphere-progress", t);

        try {
            AuthService.Session session = reResolveSession(t);
            if ("single".equals(t.mode)) {
                runSingle(t, session);
            } else if ("batch".equals(t.mode)) {
                runBatch(t, session);
            } else {
                throw new IllegalArgumentException("Unknown mode: " + t.mode);
            }
            t.status = t.cancelRequested ? "canceled" : "done";
        } catch (Throwable e) {
            t.status = "error";
            t.error = e.getClass().getSimpleName()
                    + (e.getMessage() != null ? ": " + e.getMessage() : "");
            System.err.println("[" + TAG + "] Task error: " + t.error);
        } finally {
            t.finishedAt = System.currentTimeMillis();
            broadcast("misphere-done", t);
            try { FileServer.quota().invalidateAll(); } catch (Exception ignored) {}
        }
    }

    private AuthService.Session reResolveSession(Task t) {
        AuthService auth = FileServer.auth();
        if (auth == null) throw new IllegalStateException("Server not running");
        if (t.isAnonymous) {
            AuthService.Session s = new AuthService.Session();
            s.anonymous = true;
            return s;
        }
        Config.User u = auth.config().users.get(t.username);
        if (u == null) throw new SecurityException("User no longer exists: " + t.username);
        AuthService.Session s = new AuthService.Session();
        s.username = t.username;
        s.anonymous = false;
        s.user = u;
        return s;
    }

    // ══════════════════════════════════════════════════════════════
    //  SINGLE
    // ══════════════════════════════════════════════════════════════

    private void runSingle(Task t, AuthService.Session session) throws Exception {
        VirtualResolver.Resolved src = VirtualResolver.resolve(
                FileServer.auth(), session, t.srcPath, "read");
        VirtualResolver.Resolved dst = VirtualResolver.resolve(
                FileServer.auth(), session, t.dstPath, "write");

        if (src.isRemote || dst.isRemote) {
            throw new IOException(
                    "Remote shares not supported for MiSphere conversion yet. " +
                            "Скачайте файл на локальный диск и повторите.");
        }
        if (!Files.isRegularFile(src.physicalPath)) {
            throw new IOException("Source not found: " + t.srcPath);
        }

        long srcSize = 0;
        try { srcSize = Files.size(src.physicalPath); } catch (IOException ignored) {}

        if (srcSize > 0 && dst.share != null) {
            try {
                FileServer.quota().checkWriteQuota(dst.share, session, srcSize);
            } catch (QuotaService.QuotaExceededException qee) {
                throw new IOException(qee);
            }
        }

        t.filesTotal = 1;
        t.currentFile = src.relPath;
        broadcast("misphere-progress", t);

        MISphereConverter conv = new MISphereConverter();
        try {
            conv.setFov(t.fov);
            conv.setFlipY(t.flipY);
            conv.setQuality(t.quality);

            boolean ok;
            if (t.checkFormat) {
                ok = conv.convertIfNeeded(src.physicalPath, dst.physicalPath);
            } else {
                conv.convert(src.physicalPath, dst.physicalPath);
                ok = true;
            }

            t.filesDone = 1;
            if (ok) t.filesOk = 1;
            else    t.filesSkipped = 1;
        } finally {
            try { conv.close(); } catch (Exception ignored) {}
        }

        broadcast("misphere-progress", t);
        if (dst.share != null) {
            try { FileServer.quota().invalidate(dst.share); } catch (Exception ignored) {}
        }
    }

    // ══════════════════════════════════════════════════════════════
    //  BATCH
    // ══════════════════════════════════════════════════════════════

    private void runBatch(Task t, AuthService.Session session) throws Exception {
        VirtualResolver.Resolved srcDir = VirtualResolver.resolve(
                FileServer.auth(), session, t.srcDir, "read");
        VirtualResolver.Resolved dstDir = VirtualResolver.resolve(
                FileServer.auth(), session, t.dstDir, "write");

        if (srcDir.isRemote || dstDir.isRemote) {
            throw new IOException(
                    "Remote shares not supported for MiSphere batch conversion. " +
                            "Используйте локальные share.");
        }
        if (!Files.isDirectory(srcDir.physicalPath)) {
            throw new IOException("Source directory not found: " + t.srcDir);
        }

        if (dstDir.physicalPath != null) {
            try { Files.createDirectories(dstDir.physicalPath); } catch (IOException ignored) {}
        }

        List<SourceFile> files = listSourceFiles(srcDir, t.outputPrefix);
        t.filesTotal = files.size();
        if (files.size() == 0) {
            t.status = "done";
            return;
        }

        MISphereConverter conv = new MISphereConverter();
        try {
            conv.setFov(t.fov);
            conv.setFlipY(t.flipY);
            conv.setQuality(t.quality);

            for (SourceFile sf : files) {
                if (t.cancelRequested) break;

                t.currentFile = sf.relWithinSrc;
                broadcast("misphere-progress", t);

                try {
                    VirtualResolver.Resolved dstFile =
                            buildDstResolved(dstDir, sf.relWithinSrc, t.outputPrefix);

                    if (sf.size > 0 && dstFile.share != null) {
                        try {
                            FileServer.quota().checkWriteQuota(dstFile.share, session, sf.size);
                        } catch (QuotaService.QuotaExceededException qee) {
                            throw new IOException(qee);
                        }
                    }

                    boolean ok;
                    if (t.checkFormat) {
                        ok = conv.convertIfNeeded(sf.src.physicalPath, dstFile.physicalPath);
                    } else {
                        conv.convert(sf.src.physicalPath, dstFile.physicalPath);
                        ok = true;
                    }

                    if (ok) t.filesOk++;
                    else    t.filesSkipped++;

                    if (dstFile.share != null) {
                        try { FileServer.quota().invalidate(dstFile.share); } catch (Exception ignored) {}
                    }
                } catch (Throwable e) {
                    t.filesErrors++;
                    System.err.println("[" + TAG + "] Batch file error: " + sf.relWithinSrc + " — " + e);
                }

                t.filesDone++;
                broadcast("misphere-progress", t);
            }
        } finally {
            try { conv.close(); } catch (Exception ignored) {}
        }
    }

    // ══════════════════════════════════════════════════════════════
    //  Helpers
    // ══════════════════════════════════════════════════════════════

    private List<SourceFile> listSourceFiles(VirtualResolver.Resolved srcDir,
                                             String outputPrefix) throws IOException {
        Path root = srcDir.physicalPath;
        if (root == null) throw new IOException("Not a local directory");
        if (!Files.isDirectory(root)) throw new IOException("Not a directory: " + root);

        List<SourceFile> result = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(Files::isRegularFile)
                    .filter(p -> isImageExt(p.getFileName().toString()))
                    .filter(p -> outputPrefix == null || outputPrefix.isEmpty()
                            || !p.getFileName().toString().startsWith(outputPrefix))
                    .forEach(p -> {
                        try {
                            Path rel = root.relativize(p);
                            String relStr = rel.toString().replace('\\', '/');
                            if (relStr.isEmpty()) return;

                            SourceFile sf = new SourceFile();
                            sf.relWithinSrc = relStr;
                            sf.size = Files.size(p);

                            sf.src = new VirtualResolver.Resolved();
                            sf.src.share = srcDir.share;
                            sf.src.relPath = joinRel(srcDir.relPath, relStr);
                            sf.src.physicalPath = p;
                            sf.src.isRemote = false;

                            result.add(sf);
                        } catch (IOException ignored) {}
                    });
        }
        return result;
    }

    private VirtualResolver.Resolved buildDstResolved(VirtualResolver.Resolved dstDir,
                                                      String relWithinSrc,
                                                      String outputPrefix) {
        String dirPart = "";
        String fileName = relWithinSrc;
        int slash = relWithinSrc.lastIndexOf('/');
        if (slash >= 0) {
            dirPart = relWithinSrc.substring(0, slash + 1);
            fileName = relWithinSrc.substring(slash + 1);
        }

        String base = fileName;
        int dot = fileName.lastIndexOf('.');
        if (dot > 0) base = fileName.substring(0, dot);

        String newFileName = (outputPrefix != null ? outputPrefix : "") + base + ".jpg";
        String newRel = dirPart + newFileName;

        VirtualResolver.Resolved r = new VirtualResolver.Resolved();
        r.share = dstDir.share;
        r.relPath = joinRel(dstDir.relPath, newRel);
        r.isRemote = false;
        r.physicalPath = dstDir.physicalPath.resolve(newRel).normalize();
        return r;
    }

    private static String joinRel(String base, String name) {
        String b = FileService.normalize(base == null ? "" : base);
        String n = FileService.normalize(name == null ? "" : name);
        if (b.isEmpty()) return n;
        if (n.isEmpty()) return b;
        return b + "/" + n;
    }

    private static boolean isImageExt(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.endsWith(".jpg")
                || lower.endsWith(".jpeg")
                || lower.endsWith(".png");
    }

    private void broadcast(String event, Task t) {
        try {
            if (FileServer.config() != null) {
                FileServer.broadcastEvent(event, t.toJson().toString());
            }
        } catch (Exception ignored) {}
    }
}
