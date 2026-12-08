package br.wonder.utils;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * Checks the latest GitHub release. When it's newer than the running version, downloads its jar
 * into the server's update folder (plugins/update); Paper swaps it in on the next restart.
 * Pre-releases and drafts are never picked up. The download is checked against the hash GitHub
 * publishes and must contain WonderUtils at the release's version, otherwise it is thrown away.
 */
final class UpdaterModule implements Listener {

    static final String REPO = "pdrgl777/wonderutils";
    private static final String PLUGIN_NAME = "WonderUtils";
    private static final long MAX_JAR_BYTES = 32L * 1024 * 1024;

    private final JavaPlugin plugin;
    private final HttpClient http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .followRedirects(HttpClient.Redirect.NORMAL)
        .build();
    private final AtomicBoolean running = new AtomicBoolean();
    private BukkitTask task;
    private boolean enabled = true;
    private boolean autoDownload = true;
    private int hours = 6;

    /** What OPs hear about when they join. Only touched on the main thread. */
    private String notice;

    UpdaterModule(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    void configure(boolean enabled, boolean autoDownload, int hours) {
        boolean reschedule = task == null || this.enabled != enabled || this.hours != hours;
        this.enabled = enabled;
        this.autoDownload = autoDownload;
        this.hours = hours;
        if (!reschedule) return;
        stop();
        if (enabled) {
            long period = hours * 60L * 60L * 20L;
            // first check 30 s after startup, then every few hours
            task = Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, () -> check(null), 30L * 20L, period);
        }
    }

    void stop() {
        if (task != null) task.cancel();
        task = null;
    }

    /** /wu atualizar: checks right away and answers whoever asked. */
    void checkNow(CommandSender sender) {
        say(sender, "§7[Wonder Utils] Procurando atualização...");
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> check(sender));
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (notice == null || !PanelModule.isAdmin(p)) return;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && notice != null) p.sendMessage(txt(notice));
        }, 60L);
    }

    // ------------------------------------------------------------------ the check (async)

    private void check(CommandSender requester) {
        if (!running.compareAndSet(false, true)) {
            say(requester, "§7[Wonder Utils] Já tem uma checagem rodando.");
            return;
        }
        try {
            run(requester);
        } catch (Exception ex) {
            plugin.getLogger().warning("Não deu pra checar atualização: " + ex.getMessage());
            say(requester, "§c[Wonder Utils] Não deu pra checar atualização: " + ex.getMessage());
        } finally {
            running.set(false);
        }
    }

    private void run(CommandSender requester) throws Exception {
        String current = plugin.getPluginMeta().getVersion();
        HttpResponse<String> res = http.send(api("https://api.github.com/repos/" + REPO + "/releases/latest"),
            HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (res.statusCode() == 404) {
            say(requester, "§7[Wonder Utils] Ainda não tem nenhum release publicado.");
            return;
        }
        if (res.statusCode() != 200) throw new IOException("GitHub respondeu " + res.statusCode());

        JsonObject release = JsonParser.parseString(res.body()).getAsJsonObject();
        String latest = clean(release.get("tag_name").getAsString());
        String page = str(release, "html_url");
        if (compare(latest, current) <= 0) {
            say(requester, "§a[Wonder Utils] Tá na versão mais nova (" + current + ").");
            return;
        }

        JsonObject asset = findJar(release.getAsJsonArray("assets"));
        if (asset == null) {
            String msg = "Saiu a versão " + latest + ", mas o release não tem um .jar anexado.";
            plugin.getLogger().warning(msg);
            say(requester, "§e[Wonder Utils] " + msg);
            return;
        }

        if (!autoDownload) {
            String msg = "Saiu a versão " + latest + " (você tá na " + current + "). Baixa em " + page;
            plugin.getLogger().info(msg);
            setNotice("§e[Wonder Utils] Saiu a versão §f" + latest + "§e. Baixa em §f" + page);
            say(requester, "§e[Wonder Utils] " + msg);
            return;
        }

        File updateDir = Bukkit.getUpdateFolderFile();
        Path target = updateDir.toPath().resolve(PLUGIN_NAME + "-" + latest + ".jar");
        if (Files.exists(target) && isValidJar(target, latest)) {
            announceReady(requester, latest);
            return;
        }
        download(asset, updateDir.toPath(), target, latest);
        announceReady(requester, latest);
    }

    private void download(JsonObject asset, Path dir, Path target, String version) throws Exception {
        long size = asset.get("size").getAsLong();
        if (size <= 0 || size > MAX_JAR_BYTES) throw new IOException("tamanho estranho do jar: " + size + " bytes");
        String digest = str(asset, "digest"); // "sha256:<hex>", GitHub fills it in for new uploads

        Files.createDirectories(dir);
        Path part = dir.resolve(PLUGIN_NAME + "-" + version + ".jar.part");
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(asset.get("browser_download_url").getAsString()))
                .timeout(Duration.ofMinutes(2)).header("User-Agent", "WonderUtils-Updater").GET().build();
            HttpResponse<Path> res = http.send(req, HttpResponse.BodyHandlers.ofFile(part));
            if (res.statusCode() != 200) throw new IOException("download respondeu " + res.statusCode());
            if (Files.size(part) != size) throw new IOException("o download veio incompleto");

            if (digest != null && digest.startsWith("sha256:")) {
                String expected = digest.substring(7).toLowerCase(Locale.ROOT);
                if (!expected.equals(sha256(part))) throw new IOException("o hash do arquivo não bate com o do GitHub");
            } else {
                plugin.getLogger().info("O GitHub não informou o hash desse jar; conferindo só o conteúdo.");
            }
            if (!isValidJar(part, version)) {
                throw new IOException("o jar do release não é o WonderUtils " + version);
            }
            removeOldDownloads(dir);
            Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(part);
        }
    }

    /** Only one WonderUtils jar may sit in the update folder, or Paper could pick an older one. */
    private static void removeOldDownloads(Path dir) throws IOException {
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, PLUGIN_NAME + "-*.jar")) {
            for (Path f : files) Files.deleteIfExists(f);
        }
    }

    private void announceReady(CommandSender requester, String version) {
        String msg = "Versão " + version + " baixada. Ela entra quando o servidor reiniciar.";
        plugin.getLogger().info(msg);
        setNotice("§a[Wonder Utils] Versão §f" + version + "§a baixada. Reinicia o servidor pra aplicar.");
        say(requester, "§a[Wonder Utils] " + msg);
    }

    // ------------------------------------------------------------------ helpers

    private HttpRequest api(String url) {
        return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15))
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "WonderUtils-Updater")
            .GET().build();
    }

    private static JsonObject findJar(JsonArray assets) {
        if (assets == null) return null;
        JsonObject any = null;
        for (JsonElement el : assets) {
            JsonObject a = el.getAsJsonObject();
            String name = a.get("name").getAsString().toLowerCase(Locale.ROOT);
            if (!name.endsWith(".jar") || name.contains("sources") || name.contains("javadoc")) continue;
            if (name.startsWith("wonderutils")) return a;
            if (any == null) any = a;
        }
        return any;
    }

    /** The jar must hold a plugin.yml for WonderUtils at exactly this version. */
    private static boolean isValidJar(Path jar, String version) {
        try (JarFile file = new JarFile(jar.toFile())) {
            ZipEntry entry = file.getEntry("plugin.yml");
            if (entry == null) return false;
            try (InputStream in = file.getInputStream(entry)) {
                YamlConfiguration yml = YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
                return PLUGIN_NAME.equals(yml.getString("name")) && version.equals(clean(yml.getString("version", "")));
            }
        } catch (IOException e) {
            return false;
        }
    }

    private static String sha256(Path file) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) md.update(buf, 0, n);
        }
        return HexFormat.of().formatHex(md.digest());
    }

    /** "v1.2.0" -> "1.2.0" */
    static String clean(String tag) {
        String t = tag.trim();
        return t.startsWith("v") || t.startsWith("V") ? t.substring(1) : t;
    }

    /** Compares 1.10.0 > 1.9.2, part by part. Text after a number (like "-beta") is ignored. */
    static int compare(String a, String b) {
        String[] x = a.split("[.\\-+]"), y = b.split("[.\\-+]");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int c = Integer.compare(num(x, i), num(y, i));
            if (c != 0) return c;
        }
        return 0;
    }

    private static int num(String[] parts, int i) {
        if (i >= parts.length) return 0;
        String digits = parts[i].replaceAll("^(\\d*).*$", "$1");
        try {
            return digits.isEmpty() ? 0 : Integer.parseInt(digits);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? null : e.getAsString();
    }

    private void setNotice(String text) {
        Bukkit.getScheduler().runTask(plugin, () -> notice = text);
    }

    private void say(CommandSender to, String text) {
        if (to == null) return;
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!(to instanceof Player p) || p.isOnline()) to.sendMessage(txt(text));
        });
    }

    private static Component txt(String legacy) {
        return LegacyComponentSerializer.legacySection().deserialize(legacy);
    }
}
