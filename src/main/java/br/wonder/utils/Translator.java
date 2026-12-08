package br.wonder.utils;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import org.bukkit.plugin.Plugin;

/**
 * Translates searches to English, because the head names in the database are in English.
 * Uses MyMemory (free, no key) or DeepL when a key is set. Every answer is kept in
 * traducoes.txt, so the same word is only ever asked once.
 */
final class Translator {

    private final Plugin plugin;
    private final Path file;
    private final Map<String, String> cache = new ConcurrentHashMap<>();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private volatile boolean enabled = true;
    private volatile String email = "";
    private volatile String deeplKey = "";

    Translator(Plugin plugin) {
        this.plugin = plugin;
        this.file = plugin.getDataFolder().toPath().resolve("traducoes.txt");
        load();
    }

    void configure(boolean enabled, String email, String deeplKey) {
        this.enabled = enabled;
        this.email = email == null ? "" : email.trim();
        this.deeplKey = deeplKey == null ? "" : deeplKey.trim();
    }

    /** The English version of the text, or null when off, offline or the service said no. */
    CompletableFuture<String> toEnglish(String text) {
        String key = normalize(text);
        if (!enabled || key.isEmpty()) return CompletableFuture.completedFuture(null);
        String cached = cache.get(key);
        if (cached != null) return CompletableFuture.completedFuture(cached);

        CompletableFuture<String> ask = deeplKey.isEmpty() ? myMemory(key)
            : deepl(key).exceptionallyCompose(e -> myMemory(key));
        return ask.thenApply(t -> {
            String clean = normalize(t);
            if (clean.isEmpty()) return null;
            remember(key, clean);
            return clean;
        }).exceptionally(e -> {
            plugin.getLogger().log(Level.FINE, "Tradução falhou para \"" + key + "\"", e);
            return null;
        });
    }

    private CompletableFuture<String> myMemory(String text) {
        String url = "https://api.mymemory.translated.net/get?q=" + enc(text) + "&langpair=pt%7Cen"
            + (email.isEmpty() ? "" : "&de=" + enc(email));
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(8))
            .header("User-Agent", "WonderUtils-Minecraft-Plugin").GET().build();
        return http.sendAsync(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)).thenApply(r -> {
            if (r.statusCode() != 200) throw new IllegalStateException("MyMemory HTTP " + r.statusCode());
            JsonObject json = JsonParser.parseString(r.body()).getAsJsonObject();
            JsonElement status = json.get("responseStatus");
            if (status == null || !"200".equals(status.getAsString())) {
                throw new IllegalStateException("MyMemory: " + json.get("responseDetails"));
            }
            String out = json.getAsJsonObject("responseData").get("translatedText").getAsString();
            if (out.toUpperCase(Locale.ROOT).contains("MYMEMORY WARNING")) throw new IllegalStateException(out);
            return unescape(out);
        });
    }

    private CompletableFuture<String> deepl(String text) {
        String host = deeplKey.endsWith(":fx") ? "https://api-free.deepl.com" : "https://api.deepl.com";
        String body = "text=" + enc(text) + "&target_lang=EN-US";
        HttpRequest req = HttpRequest.newBuilder(URI.create(host + "/v2/translate")).timeout(Duration.ofSeconds(8))
            .header("Authorization", "DeepL-Auth-Key " + deeplKey)
            .header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return http.sendAsync(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)).thenApply(r -> {
            if (r.statusCode() != 200) throw new IllegalStateException("DeepL HTTP " + r.statusCode());
            JsonObject json = JsonParser.parseString(r.body()).getAsJsonObject();
            return json.getAsJsonArray("translations").get(0).getAsJsonObject().get("text").getAsString();
        });
    }

    // ------------------------------------------------------------------ cache file

    private void load() {
        if (!Files.exists(file)) return;
        try {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            for (String line : lines) {
                int tab = line.indexOf('\t');
                if (tab > 0 && tab < line.length() - 1) cache.put(line.substring(0, tab), line.substring(tab + 1));
            }
        } catch (IOException e) {
            plugin.getLogger().warning("Não deu pra ler traducoes.txt: " + e.getMessage());
        }
    }

    /** Runs on the HTTP thread, never the server thread: appending one line is enough. */
    private synchronized void remember(String from, String to) {
        if (to.equals(cache.put(from, to))) return;
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, from + "\t" + to + System.lineSeparator(), StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            plugin.getLogger().warning("Não deu pra salvar traducoes.txt: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ helpers

    static String normalize(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT).replaceAll("[\\t\\r\\n]+", " ").replaceAll("\\s+", " ").trim();
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static String unescape(String s) {
        return s.replace("&#39;", "'").replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&amp;", "&");
    }
}
