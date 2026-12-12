package br.wonder.utils;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * Every alarm, kept in memory and saved to alarmes.yml. Players are always stored by UUID (names
 * are only kept for display, since Bedrock names carry a prefix and anyone can rename).
 * Saving is debounced and the file is written off the main thread.
 */
final class AlarmStore {

    record Pos(UUID world, int x, int y, int z) {
        static Pos of(Block b) {
            return new Pos(b.getWorld().getUID(), b.getX(), b.getY(), b.getZ());
        }
    }

    /** One visit: the same player, events less than a few seconds apart. Actions keep their order. */
    static final class Visit {
        UUID player;
        String name;
        boolean trusted;
        long start;
        long end;
        final LinkedHashMap<String, Integer> actions = new LinkedHashMap<>();
    }

    static final class Alarm {
        final UUID id;
        UUID owner;
        String ownerName;
        String name;
        long created;
        /** False while it's an item (picked up by the owner, someone with access or an admin). */
        boolean placed;
        Pos pos;
        final Set<UUID> access = new LinkedHashSet<>();
        final Map<UUID, String> accessNames = new HashMap<>();
        /** The owner's scoreboard team can see it too. */
        boolean team;
        /** Newest first. */
        final List<Visit> visits = new ArrayList<>();

        Alarm(UUID id) {
            this.id = id;
        }
    }

    private final Plugin plugin;
    private final File file;
    private final Map<UUID, Alarm> byId = new LinkedHashMap<>();
    private final Map<Pos, Alarm> byPos = new HashMap<>();
    private final Map<UUID, Integer> limits = new HashMap<>();
    private final Map<UUID, List<String>> pending = new HashMap<>();
    private BukkitTask saveTask;

    AlarmStore(Plugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "alarmes.yml");
        load();
    }

    // ------------------------------------------------------------------ lookups

    /** The cheap lookup the vibration event does first; null for any block that isn't an alarm. */
    Alarm at(Block b) {
        if (byPos.isEmpty()) return null;
        return byPos.get(Pos.of(b));
    }

    boolean isEmpty() {
        return byPos.isEmpty();
    }

    Alarm get(UUID id) {
        if (id == null) return null;
        return byId.get(id);
    }

    List<Alarm> all() {
        return new ArrayList<>(byId.values());
    }

    List<Alarm> ownedBy(UUID owner) {
        List<Alarm> out = new ArrayList<>();
        for (Alarm a : byId.values()) if (a.owner.equals(owner)) out.add(a);
        return out;
    }

    int placedCount(UUID owner) {
        int n = 0;
        for (Alarm a : byId.values()) if (a.placed && a.owner.equals(owner)) n++;
        return n;
    }

    Integer limitOf(UUID player) {
        return limits.get(player);
    }

    void setLimit(UUID player, Integer limit) {
        if (limit == null) limits.remove(player);
        else limits.put(player, limit);
        saveLater();
    }

    // ------------------------------------------------------------------ changes

    Alarm create(UUID owner, String ownerName, String name) {
        Alarm a = new Alarm(UUID.randomUUID());
        a.owner = owner;
        a.ownerName = ownerName;
        a.name = name;
        a.created = System.currentTimeMillis();
        byId.put(a.id, a);
        saveLater();
        return a;
    }

    void place(Alarm a, Block b) {
        if (a.placed && a.pos != null) byPos.remove(a.pos);
        a.pos = Pos.of(b);
        a.placed = true;
        byPos.put(a.pos, a);
        saveLater();
    }

    /** Picked up as an item: keeps every bit of its data. */
    void unplace(Alarm a) {
        if (a.pos != null) byPos.remove(a.pos, a);
        a.placed = false;
        saveLater();
    }

    void delete(Alarm a) {
        byId.remove(a.id);
        if (a.pos != null) byPos.remove(a.pos, a);
        saveLater();
    }

    void addPending(UUID owner, String text, int max) {
        List<String> list = pending.computeIfAbsent(owner, k -> new ArrayList<>());
        list.add(text);
        while (list.size() > max) list.remove(0);
        saveLater();
    }

    List<String> takePending(UUID owner) {
        List<String> list = pending.remove(owner);
        if (list != null) saveLater();
        return list == null ? List.of() : list;
    }

    // ------------------------------------------------------------------ file

    void saveLater() {
        if (saveTask != null) return;
        saveTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            saveTask = null;
            String text = serialize();
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> write(text));
        }, 100L);
    }

    /** On shutdown: write right away, on this thread. */
    void flush() {
        if (saveTask != null) {
            saveTask.cancel();
            saveTask = null;
        }
        write(serialize());
    }

    private synchronized void write(String text) {
        try {
            Path target = file.toPath();
            Files.createDirectories(target.getParent());
            Path tmp = target.resolveSibling("alarmes.yml.tmp");
            Files.writeString(tmp, text, StandardCharsets.UTF_8);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            plugin.getLogger().warning("Não deu pra salvar alarmes.yml: " + e.getMessage());
        }
    }

    private String serialize() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<UUID, Integer> e : limits.entrySet()) y.set("limites." + e.getKey(), e.getValue());
        for (Map.Entry<UUID, List<String>> e : pending.entrySet()) y.set("avisos-pendentes." + e.getKey(), e.getValue());
        for (Alarm a : byId.values()) {
            String p = "alarmes." + a.id + ".";
            y.set(p + "dono", a.owner.toString());
            y.set(p + "nome-do-dono", a.ownerName);
            y.set(p + "nome", a.name);
            y.set(p + "criado", a.created);
            y.set(p + "colocado", a.placed);
            if (a.pos != null) {
                y.set(p + "mundo", a.pos.world().toString());
                y.set(p + "x", a.pos.x());
                y.set(p + "y", a.pos.y());
                y.set(p + "z", a.pos.z());
            }
            y.set(p + "time", a.team);
            for (UUID u : a.access) y.set(p + "acesso." + u, a.accessNames.getOrDefault(u, "?"));
            List<Map<String, Object>> visits = new ArrayList<>();
            for (Visit v : a.visits) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("jogador", v.player.toString());
                m.put("nome", v.name);
                m.put("tem-acesso", v.trusted);
                m.put("inicio", v.start);
                m.put("fim", v.end);
                m.put("acoes", new LinkedHashMap<>(v.actions));
                visits.add(m);
            }
            y.set(p + "visitas", visits);
        }
        return y.saveToString();
    }

    private void load() {
        if (!file.isFile()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection lim = y.getConfigurationSection("limites");
        if (lim != null) for (String k : lim.getKeys(false)) {
            UUID u = uuid(k);
            if (u != null) limits.put(u, lim.getInt(k));
        }
        ConfigurationSection pen = y.getConfigurationSection("avisos-pendentes");
        if (pen != null) for (String k : pen.getKeys(false)) {
            UUID u = uuid(k);
            if (u != null) pending.put(u, new ArrayList<>(pen.getStringList(k)));
        }
        ConfigurationSection al = y.getConfigurationSection("alarmes");
        if (al == null) return;
        for (String k : al.getKeys(false)) {
            ConfigurationSection s = al.getConfigurationSection(k);
            UUID id = uuid(k), owner = s == null ? null : uuid(s.getString("dono"));
            if (id == null || owner == null) continue;
            Alarm a = new Alarm(id);
            a.owner = owner;
            a.ownerName = s.getString("nome-do-dono", "?");
            a.name = s.getString("nome", "Alarme");
            a.created = s.getLong("criado");
            a.placed = s.getBoolean("colocado");
            UUID world = uuid(s.getString("mundo"));
            if (world != null) a.pos = new Pos(world, s.getInt("x"), s.getInt("y"), s.getInt("z"));
            a.team = s.getBoolean("time");
            ConfigurationSection acc = s.getConfigurationSection("acesso");
            if (acc != null) for (String u : acc.getKeys(false)) {
                UUID uu = uuid(u);
                if (uu == null) continue;
                a.access.add(uu);
                a.accessNames.put(uu, acc.getString(u, "?"));
            }
            for (Map<?, ?> m : s.getMapList("visitas")) {
                UUID pl = uuid(String.valueOf(m.get("jogador")));
                if (pl == null) continue;
                Visit v = new Visit();
                v.player = pl;
                v.name = String.valueOf(m.get("nome"));
                v.trusted = Boolean.TRUE.equals(m.get("tem-acesso"));
                v.start = num(m.get("inicio"));
                v.end = num(m.get("fim"));
                if (m.get("acoes") instanceof Map<?, ?> acts) {
                    for (Map.Entry<?, ?> e : acts.entrySet()) v.actions.put(String.valueOf(e.getKey()), (int) num(e.getValue()));
                }
                a.visits.add(v);
            }
            byId.put(id, a);
            if (a.placed && a.pos != null) byPos.put(a.pos, a);
        }
    }

    private static long num(Object o) {
        return o instanceof Number n ? n.longValue() : 0L;
    }

    private static UUID uuid(String s) {
        try {
            return s == null ? null : UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
