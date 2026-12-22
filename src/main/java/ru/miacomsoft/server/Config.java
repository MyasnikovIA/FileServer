package ru.miacomsoft.server;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public class Config {

    public int port = 8080;
    public String host = "0.0.0.0";
    public String basePath = "";
    public String webPath = "www";

    public boolean httpsEnabled = false;
    public String httpsCert = "";
    public String httpsKey = "";
    public String httpsKeystore = "";
    public String httpsPassword = "";

    public String consoleShell = "";
    public String consoleCwd = "";
    public long consoleTimeoutSec = 300;
    public long consoleMaxOutputBytes = 1024 * 1024;

    public boolean hermesEnabled = false;
    public String hermesTitle = "Hermes Agent";
    public String hermesIcon  = "☤";
    public String hermesShell = "";
    public String hermesCwd   = "";
    public List<String> hermesCommands = new ArrayList<>();
    public long hermesStartupDelayMs = 800;
    public long hermesCommandDelayMs = 300;

    public boolean videoChatEnabled = false;
    public int videoChatPort = 8081;
    public String wsGuid = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";

    public boolean ollamaEnabled = true;
    public String ollamaBinary = "ollama";
    public String ollamaCwd = "";

    public boolean desktopEnabled = true;
    public String desktopRoot = "Desktop";

    public boolean misphereEnabled = true;

    public Map<String, User> users = new LinkedHashMap<>();
    public List<Share> shares = new ArrayList<>();

    public static class User {
        public String name = "";
        public String password = "";
        public long quotaMb = -1;
        public boolean consoleEnabled = false;
        public boolean hasQuota() { return quotaMb >= 0; }
    }

    public static class Share {
        public String name = "";
        /** Для local share — путь на локальном диске.
         *  Для remote share — путь на удалённом сервере ("" = корень удалённого). */
        public String physical = "";
        public String type = "folder";
        public Set<String> access = new HashSet<>();
        public boolean anonymous = false;
        public Set<String> users = new HashSet<>();
        public long quotaMb = -1;

        public String remoteUrl  = "";
        public String remoteUser = "";
        public String remotePass = "";

        public boolean isFolder() { return "folder".equalsIgnoreCase(type); }
        public boolean isFile()   { return !isFolder(); }
        public boolean isRoot()   { return name == null || name.isEmpty(); }
        public boolean hasRead()   { return access.contains("read");   }
        public boolean hasWrite()  { return access.contains("write");  }
        public boolean hasDelete() { return access.contains("delete"); }
        public boolean hasQuota()  { return quotaMb >= 0; }

        public boolean isRemote() {
            return remoteUrl != null && !remoteUrl.isEmpty();
        }

        public boolean visibleTo(String username, boolean anonymousSession) {
            if (anonymous) return true;
            if (anonymousSession) return false;
            return username != null && users.contains(username);
        }

        public Path physicalPath() {
            if (isRemote()) return null;
            return java.nio.file.Paths.get(physical).toAbsolutePath().normalize();
        }
    }

    // ============================================================
    // Шаблон конфигурации по умолчанию
    // ------------------------------------------------------------
    // Совпадает с config.json из Части 1. Записывается в файл
    // методом ensureDefault() при первом запуске сервера.
    // ============================================================
    public static final String DEFAULT_CONFIG_TEMPLATE =
            "{\n" +
                    "  # ============================================================\n" +
                    "  # FileServer — конфигурация\n" +
                    "  # ------------------------------------------------------------\n" +
                    "  # Формат: JSON с комментариями (# и //) — комментарии\n" +
                    "  # вырезаются перед парсингом, их можно писать где угодно.\n" +
                    "  #\n" +
                    "  # Файл можно редактировать «на лету» — сервер подхватит\n" +
                    "  # изменения автоматически (см. ConfigWatcher, каждые ~1 сек).\n" +
                    "  # Требуют перезапуска сервера: http.port, http.host,\n" +
                    "  # http.basePath, https.*, web — это параметры запуска.\n" +
                    "  # ============================================================\n" +
                    "\n" +
                    "  # ------------------------------------------------------------\n" +
                    "  # HTTP — сетевые параметры\n" +
                    "  # ------------------------------------------------------------\n" +
                    "  \"http\": {\n" +
                    "    # port: порт для прослушивания.\n" +
                    "    #   Варианты: 8080 (по умолчанию), 9090, 80 (нужны права root),\n" +
                    "    #             8443 (для HTTPS без прокси).\n" +
                    "    \"port\": 8080,\n" +
                    "\n" +
                    "    # host: интерфейс для привязки.\n" +
                    "    #   Варианты:\n" +
                    "    #     \"0.0.0.0\"    — все IPv4-интерфейсы (доступ из сети и снаружи)\n" +
                    "    #     \"127.0.0.1\"  — только loopback (только с этой машины)\n" +
                    "    #     \"::\"         — все IPv6-интерфейсы\n" +
                    "    #     \"::1\"        — только IPv6 loopback\n" +
                    "    #     \"192.168.1.10\" — только конкретный IP\n" +
                    "    \"host\": \"0.0.0.0\",\n" +
                    "\n" +
                    "    # basePath: префикс контекста (например \"/file\"), под которым\n" +
                    "    # сервер принимает запросы. Используется за nginx на подпути.\n" +
                    "    #   Варианты: \"\" (корень) | \"/file\" | \"/files\"\n" +
                    "    # ПРИМЕЧАНИЕ: изменение требует перезапуска сервера.\n" +
                    "    \"basePath\": \"\"\n" +
                    "  },\n" +
                    "\n" +
                    "  # ------------------------------------------------------------\n" +
                    "  # WEB — каталог со статикой (HTML/JS/CSS клиента)\n" +
                    "  # ------------------------------------------------------------\n" +
                    "  # web: путь к каталогу статики.\n" +
                    "  #   Варианты: \"www\" | \"./web\" | \"C:/app/www\" | \"/var/www/filebd\"\n" +
                    "  # ПРИМЕЧАНИЕ: изменение требует перезапуска сервера.\n" +
                    "  \"web\": \"www\",\n" +
                    "\n" +
                    "  # ------------------------------------------------------------\n" +
                    "  # HTTPS — шифрование (TLS)\n" +
                    "  # ------------------------------------------------------------\n" +
                    "  # Вариант A (PEM-файлы):  \"enabled\": true, \"cert\": \"...\", \"key\": \"...\"\n" +
                    "  # Вариант B (PKCS#12):    \"enabled\": true, \"keystore\": \"...\", \"password\": \"...\"\n" +
                    "  # Вариант C (выкл):       \"enabled\": false\n" +
                    "  # ПРИМЕЧАНИЕ: изменение требует перезапуска сервера.\n" +
                    "  \"https\": {\n" +
                    "    \"enabled\": false,\n" +
                    "    \"cert\": \"\",\n" +
                    "    \"key\": \"\",\n" +
                    "    \"keystore\": \"\",\n" +
                    "    \"password\": \"\"\n" +
                    "  },\n" +
                    "\n" +
                    "  # ------------------------------------------------------------\n" +
                    "  # CONSOLE — встроенный терминал (только для console:true)\n" +
                    "  # ------------------------------------------------------------\n" +
                    "  \"console\": {\n" +
                    "    # shell: оболочка. Варианты:\n" +
                    "    #   \"\" | \"cmd.exe\" | \"powershell.exe\" | \"/bin/bash\" | \"/bin/sh\"\n" +
                    "    \"shell\": \"\",\n" +
                    "    # cwd: рабочий каталог. Варианты: \"\" | \"C:/\" | \"/home/user\"\n" +
                    "    \"cwd\": \"\",\n" +
                    "    # timeoutSec: таймаут на команду, сек. Варианты: 60 | 300 | 3600\n" +
                    "    \"timeoutSec\": 300,\n" +
                    "    # maxOutputBytes: лимит вывода, байт. Варианты: 1048576 | 4194304\n" +
                    "    \"maxOutputBytes\": 1048576\n" +
                    "  },\n" +
                    "\n" +
                    "  # ------------------------------------------------------------\n" +
                    "  # HERMES — профиль консоли «Hermes Agent»\n" +
                    "  # ------------------------------------------------------------\n" +
                    "  \"hermes\": {\n" +
                    "    \"enabled\": false,\n" +
                    "    \"title\": \"Hermes Agent\",\n" +
                    "    \"icon\": \"☤\",\n" +
                    "    \"shell\": \"\",\n" +
                    "    \"cwd\": \"\",\n" +
                    "    \"startupDelayMs\": 800,\n" +
                    "    \"commandDelayMs\": 300,\n" +
                    "    \"commands\": []\n" +
                    "  },\n" +
                    "\n" +
                    "  # ------------------------------------------------------------\n" +
                    "  # VIDEOCHAT — WebRTC-сигналинг для видеотрансляций\n" +
                    "  # ------------------------------------------------------------\n" +
                    "  \"videochat\": {\n" +
                    "    # enabled: true — включён, false — отключён\n" +
                    "    \"enabled\": true,\n" +
                    "    # port: порт WebSocket-сигналинга. Варианты: 8081 | 9000 | 9500\n" +
                    "    \"port\": 8081,\n" +
                    "    # wsGuid: GUID для WebSocket-рукопожатия (RFC 6455). Обычно не меняют.\n" +
                    "    \"wsGuid\": \"258EAFA5-E914-47DA-95CA-C5AB0DC85B11\"\n" +
                    "  },\n" +
                    "\n" +
                    "  # ------------------------------------------------------------\n" +
                    "  # OLLAMA — интеграция с локальным Ollama CLI (LLM-модели)\n" +
                    "  # ------------------------------------------------------------\n" +
                    "  \"ollama\": {\n" +
                    "    \"enabled\": true,\n" +
                    "    # binary: имя или путь к ollama.\n" +
                    "    #   Варианты: \"ollama\" (из PATH) | \"C:/ollama/ollama.exe\" | \"/usr/local/bin/ollama\"\n" +
                    "    \"binary\": \"ollama\",\n" +
                    "    \"cwd\": \"\"\n" +
                    "  },\n" +
                    "\n" +
                    "  # ------------------------------------------------------------\n" +
                    "  # DESKTOP — персональный рабочий стол\n" +
                    "  # ------------------------------------------------------------\n" +
                    "  # Каждый пользователь получает СВОЙ рабочий стол: сервер\n" +
                    "  # отдаёт виртуальный share «Desktop» как каталог\n" +
                    "  #   <root>/<username>          (для анонима — <root>/anonymous)\n" +
                    "  # На рабочем столе хранятся файлы/папки/ярлыки пользователя.\n" +
                    "  \"desktop\": {\n" +
                    "    # enabled: true — включить рабочий стол, false — отключить\n" +
                    "    \"enabled\": true,\n" +
                    "    # root: базовая папка рабочих столов.\n" +
                    "    #   Варианты: \"Desktop\" (относительно каталога запуска) |\n" +
                    "    #             \"C:/FileServer/Desktop\" | \"/srv/fileserver/Desktop\"\n" +
                    "    \"root\": \"Desktop\"\n" +
                    "  },\n" +
                    "\n" +
                    "  # ------------------------------------------------------------\n" +
                    "  # MISPHERE — конвертация dual-fisheye → equirectangular (360°)\n" +
                    "  # ------------------------------------------------------------\n" +
                    "  # Склейка двух снимков «рыбий глаз» (Xiaomi Mi Sphere и др.)\n" +
                    "  # в одну панораму. Работает на OpenCV (локальные share).\n" +
                    "  \"misphere\": {\n" +
                    "    # enabled: true — включить конвертер, false — отключить\n" +
                    "    \"enabled\": true\n" +
                    "  },\n" +
                    "\n" +
                    "  # ------------------------------------------------------------\n" +
                    "  # USERS — пользователи\n" +
                    "  # ------------------------------------------------------------\n" +
                    "  # name: уникальный логин; password: пароль (\"\" = без пароля);\n" +
                    "  # quota: общая квота МБ (-1 = без лимита, 0 = запрет записи);\n" +
                    "  # console: разрешить терминал (нужен console.enabled).\n" +
                    "  \"users\": [\n" +
                    "    {\n" +
                    "      \"name\": \"admin\",\n" +
                    "      \"password\": \"admin\",\n" +
                    "      \"quota\": -1,\n" +
                    "      \"console\": true\n" +
                    "    }\n" +
                    "  ],\n" +
                    "\n" +
                    "  # ------------------------------------------------------------\n" +
                    "  # SHARES — общие ресурсы (виртуальные папки и файлы)\n" +
                    "  # ------------------------------------------------------------\n" +
                    "  # name: виртуальное имя (\"\" = root share);\n" +
                    "  # physical: путь на диске (для remote — путь на удалённом, \"\" = корень);\n" +
                    "  # type: \"folder\" (по умолчанию) | \"file\";\n" +
                    "  # access: массив из \"read\", \"write\", \"delete\" (по умолч. [\"read\"]);\n" +
                    "  # anonymous: true — доступ без авторизации; false — только users[];\n" +
                    "  # users: список логинов (при anonymous:false);\n" +
                    "  # quota: лимит записи в share, МБ (-1 = без лимита).\n" +
                    "  #\n" +
                    "  # === REMOTE SHARE ===\n" +
                    "  # Для проксирования к другому FileServer добавьте:\n" +
                    "  #   \"URL\":       \"https://example.com/file\"  — базовый URL\n" +
                    "  #   \"user_name\": \"admin\"                     — логин на удалённом\n" +
                    "  #   \"user_pass\": \"admin\"                     — пароль на удалённом\n" +
                    "  \"shares\": [\n" +
                    "    {\n" +
                    "      \"name\": \"\",\n" +
                    "      \"physical\": \".\",\n" +
                    "      \"type\": \"folder\",\n" +
                    "      \"access\": [\"read\", \"write\", \"delete\"],\n" +
                    "      \"anonymous\": false,\n" +
                    "      \"users\": [\"admin\"],\n" +
                    "      \"quota\": -1\n" +
                    "    }\n" +
                    "  ]\n" +
                    "}\n";

    // ============================================================
    // Создание дефолтного config.json, если файла нет
    // ============================================================
    //
    // Возвращает:
    //   • true  — файл был создан (с шаблоном по умолчанию);
    //   • false — файл уже существует (ничего не пишем).
    //
    // Применяется в FileServer.main() ДО Config.load():
    //   boolean created = Config.ensureDefault(configPath);
    //   if (created) System.out.println("[FileServer] создан config.json по умолчанию");
    //   config = Config.load(configPath);
    // ============================================================
    public static boolean ensureDefault(Path configPath) throws IOException {
        if (configPath == null) return false;
        if (Files.exists(configPath)) return false;

        Path parent = configPath.getParent();
        if (parent != null && !Files.exists(parent)) {
            Files.createDirectories(parent);
        }
        Files.write(configPath, DEFAULT_CONFIG_TEMPLATE.getBytes(StandardCharsets.UTF_8));
        return true;
    }

    // ============================================================
    // Загрузка
    // ============================================================

    public static Config load(Path configPath) throws IOException {
        if (!Files.exists(configPath)) {
            throw new IOException("Config file not found: " + configPath);
        }
        String raw = new String(Files.readAllBytes(configPath), StandardCharsets.UTF_8);
        String cleanJson = JsonCommentsStripper.strip(raw);
        JSONObject root = new JSONObject(cleanJson);

        Config cfg = new Config();

        JSONObject http = root.optJSONObject("http");
        if (http != null) {
            cfg.port = http.optInt("port", cfg.port);
            cfg.host = http.optString("host", cfg.host);

            String bp = http.optString("basePath", "").trim();
            if (!bp.isEmpty()) {
                if (!bp.startsWith("/")) bp = "/" + bp;
                while (bp.endsWith("/")) bp = bp.substring(0, bp.length() - 1);
                cfg.basePath = bp;
            }
        }

        JSONObject https = root.optJSONObject("https");
        if (https != null) {
            cfg.httpsEnabled = https.optBoolean("enabled", false);
            cfg.httpsCert = https.optString("cert", "");
            cfg.httpsKey = https.optString("key", "");
            cfg.httpsKeystore = https.optString("keystore", "");
            cfg.httpsPassword = https.optString("password", "");
        }

        String web = root.optString("web", "");
        if (web != null && !web.trim().isEmpty()) cfg.webPath = web.trim();

        JSONObject console = root.optJSONObject("console");
        if (console != null) {
            cfg.consoleShell = console.optString("shell", "");
            cfg.consoleCwd = console.optString("cwd", "");
            cfg.consoleTimeoutSec = console.optLong("timeoutSec", 300);
            cfg.consoleMaxOutputBytes = console.optLong("maxOutputBytes", 1024 * 1024);
        }

        JSONObject hermes = root.optJSONObject("hermes");
        if (hermes != null) {
            cfg.hermesEnabled = hermes.optBoolean("enabled", false);
            cfg.hermesTitle   = hermes.optString("title", "Hermes Agent").trim();
            cfg.hermesIcon    = hermes.optString("icon",  "☤").trim();
            cfg.hermesShell   = hermes.optString("shell", "").trim();
            cfg.hermesCwd     = hermes.optString("cwd",   "").trim();
            cfg.hermesStartupDelayMs = hermes.optLong("startupDelayMs", 800);
            cfg.hermesCommandDelayMs = hermes.optLong("commandDelayMs", 300);

            JSONArray cmds = hermes.optJSONArray("commands");
            if (cmds != null) {
                for (int i = 0; i < cmds.length(); i++) {
                    String c = cmds.optString(i, "").trim();
                    if (!c.isEmpty()) cfg.hermesCommands.add(c);
                }
            }
        }

        JSONObject vc = root.optJSONObject("videochat");
        if (vc != null) {
            cfg.videoChatEnabled = vc.optBoolean("enabled", false);
            cfg.videoChatPort = vc.optInt("port", 8081);
            String guid = vc.optString("wsGuid", "").trim();
            if (!guid.isEmpty()) cfg.wsGuid = guid;
        }

        JSONObject ol = root.optJSONObject("ollama");
        if (ol != null) {
            cfg.ollamaEnabled = ol.optBoolean("enabled", true);
            String bin = ol.optString("binary", "ollama").trim();
            if (!bin.isEmpty()) cfg.ollamaBinary = bin;
            cfg.ollamaCwd = ol.optString("cwd", "").trim();
        }

        JSONObject dsk = root.optJSONObject("desktop");
        if (dsk != null) {
            cfg.desktopEnabled = dsk.optBoolean("enabled", true);
            String dr = dsk.optString("root", "Desktop").trim();
            if (!dr.isEmpty()) cfg.desktopRoot = dr;
        }

        JSONObject msp = root.optJSONObject("misphere");
        if (msp != null) {
            cfg.misphereEnabled = msp.optBoolean("enabled", true);
        }

        JSONArray arrU = root.optJSONArray("users");
        if (arrU != null) {
            for (int i = 0; i < arrU.length(); i++) {
                JSONObject u = arrU.getJSONObject(i);
                User user = new User();
                user.name = u.optString("name", "").trim();
                user.password = u.optString("password", "");
                user.quotaMb = u.optLong("quota", -1);
                user.consoleEnabled = u.optBoolean("console", false);
                if (user.name.isEmpty()) continue;
                cfg.users.put(user.name, user);
            }
        }

        boolean rootShareLogged = false;
        JSONArray arrS = root.optJSONArray("shares");
        if (arrS != null) {
            for (int i = 0; i < arrS.length(); i++) {
                JSONObject s = arrS.getJSONObject(i);
                Share sh = new Share();
                sh.name     = s.optString("name", "").trim();
                sh.physical = s.optString("physical", "").trim();
                sh.type     = s.optString("type", "folder").toLowerCase();
                sh.anonymous = s.optBoolean("anonymous", false);
                sh.quotaMb  = s.optLong("quota", -1);

                String rUrl = s.optString("URL", "");
                if (rUrl == null || rUrl.isEmpty()) rUrl = s.optString("remoteUrl", "");
                rUrl = rUrl == null ? "" : rUrl.trim();
                while (rUrl.endsWith("/")) rUrl = rUrl.substring(0, rUrl.length() - 1);
                sh.remoteUrl = rUrl;

                String rUser = s.optString("user_name", "");
                if (rUser == null || rUser.isEmpty()) rUser = s.optString("remoteUser", "");
                sh.remoteUser = rUser == null ? "" : rUser.trim();

                String rPass = s.optString("user_pass", "");
                if (rPass == null || rPass.isEmpty()) rPass = s.optString("remotePass", "");
                sh.remotePass = rPass == null ? "" : rPass;

                JSONArray acc = s.optJSONArray("access");
                if (acc != null) {
                    for (int k = 0; k < acc.length(); k++) {
                        sh.access.add(acc.getString(k).toLowerCase());
                    }
                }
                if (sh.access.isEmpty()) sh.access.add("read");

                JSONArray us = s.optJSONArray("users");
                if (us != null) {
                    for (int k = 0; k < us.length(); k++) {
                        sh.users.add(us.getString(k));
                    }
                }

                if (!sh.isRemote() && sh.physical.isEmpty()) continue;

                if (sh.isRoot()) {
                    if (rootShareLogged) continue;
                    rootShareLogged = true;
                }
                cfg.shares.add(sh);
            }
        }

        return cfg;
    }

    // ============================================================
    // Переливание содержимого (hot-reload)
    // ============================================================

    public void copyFrom(Config other) {
        if (other == null) return;

        this.port = other.port;
        this.host = other.host;
        this.basePath = other.basePath;
        this.webPath = other.webPath;

        this.httpsEnabled = other.httpsEnabled;
        this.httpsCert = other.httpsCert;
        this.httpsKey = other.httpsKey;
        this.httpsKeystore = other.httpsKeystore;
        this.httpsPassword = other.httpsPassword;

        this.consoleShell = other.consoleShell;
        this.consoleCwd = other.consoleCwd;
        this.consoleTimeoutSec = other.consoleTimeoutSec;
        this.consoleMaxOutputBytes = other.consoleMaxOutputBytes;

        this.hermesEnabled = other.hermesEnabled;
        this.hermesTitle = other.hermesTitle;
        this.hermesIcon = other.hermesIcon;
        this.hermesShell = other.hermesShell;
        this.hermesCwd = other.hermesCwd;
        this.hermesCommands = new ArrayList<>(other.hermesCommands);
        this.hermesStartupDelayMs = other.hermesStartupDelayMs;
        this.hermesCommandDelayMs = other.hermesCommandDelayMs;

        this.videoChatEnabled = other.videoChatEnabled;
        this.videoChatPort = other.videoChatPort;
        this.wsGuid = other.wsGuid;

        this.ollamaEnabled = other.ollamaEnabled;
        this.ollamaBinary = other.ollamaBinary;
        this.ollamaCwd = other.ollamaCwd;

        this.desktopEnabled = other.desktopEnabled;
        this.desktopRoot = other.desktopRoot;
        this.misphereEnabled = other.misphereEnabled;

        this.users.clear();
        this.users.putAll(other.users);

        this.shares.clear();
        this.shares.addAll(other.shares);
    }

    public Share findShare(String name) {
        if (name == null || name.isEmpty()) return null;
        for (Share sh : shares) {
            if (sh.isRoot()) continue;
            if (sh.name.equals(name)) return sh;
        }
        return null;
    }

    public Share findRootShare() {
        for (Share sh : shares) {
            if (sh.isRoot()) return sh;
        }
        return null;
    }

    // ============================================================
    // Рабочий стол (много-пользовательский)
    // ------------------------------------------------------------
    // Виртуальный share «Desktop» отдаёт каждому пользователю его
    // собственный каталог: <desktopRoot>/<username> (анонимам —
    // <desktopRoot>/anonymous). Каталог создаётся лениво.
    // ============================================================
    public Share buildDesktopShare(String username) {
        Share sh = new Share();
        sh.name = "Desktop";
        sh.type = "folder";
        sh.access = new HashSet<>(Arrays.asList("read", "write", "delete"));
        sh.anonymous = true; // виден всем; физический путь — персональный
        sh.quotaMb = -1;
        String userDir = (username == null || username.isEmpty()) ? "anonymous" : username;
        sh.physical = desktopRoot + "/" + userDir;
        try {
            Path p = java.nio.file.Paths.get(sh.physical).toAbsolutePath().normalize();
            if (!Files.exists(p)) Files.createDirectories(p);
        } catch (Exception ignored) {}
        return sh;
    }

    /** true, если включён персональный рабочий стол и share «Desktop» не задан явно. */
    public boolean desktopShareEnabled() {
        return desktopEnabled && findShare("Desktop") == null;
    }
}