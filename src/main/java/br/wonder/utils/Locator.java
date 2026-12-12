package br.wonder.utils;

import io.papermc.paper.event.player.AsyncChatEvent;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

/**
 * Shows a player where a block is: on Java it glows through walls (only for them), and everyone gets
 * the distance and an arrow in the action bar. Typing C or Cancelar in chat stops it.
 */
final class Locator implements Listener {

    private static final long MILLIS = 120_000;

    private final class Track {
        final UUID world;
        final int x, y, z;
        final String name;
        final BooleanSupplier stillThere;
        final long until = System.currentTimeMillis() + MILLIS;
        BlockDisplay glow;

        Track(Block b, String name, BooleanSupplier stillThere) {
            this.world = b.getWorld().getUID();
            this.x = b.getX();
            this.y = b.getY();
            this.z = b.getZ();
            this.name = name;
            this.stillThere = stillThere;
        }
    }

    private final Plugin plugin;
    private final Map<UUID, Track> tracks = new ConcurrentHashMap<>();
    private BukkitTask task;

    Locator(Plugin plugin) {
        this.plugin = plugin;
    }

    void start(Player p, Block b, String name, Color color, BooleanSupplier stillThere) {
        stop(p.getUniqueId(), null);
        Track t = new Track(b, name, stillThere);
        World w = b.getWorld();
        t.glow = w.spawn(b.getLocation(), BlockDisplay.class, d -> {
            d.setBlock(b.getBlockData());
            d.setGlowing(true);
            d.setGlowColorOverride(color);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setTransformation(new Transformation(new Vector3f(-0.01f), new AxisAngle4f(),
                new Vector3f(1.02f), new AxisAngle4f()));
            d.setViewRange(4f);
            d.setPersistent(false);
            d.setVisibleByDefault(false);
        });
        p.showEntity(plugin, t.glow);
        tracks.put(p.getUniqueId(), t);
        p.sendMessage(txt("§a" + name + "§a: localizando. Escreva §fC §aou §fCancelar §ano chat pra parar."));
        if (task == null) task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 5L);
    }

    void stopAll() {
        for (UUID id : List.copyOf(tracks.keySet())) stop(id, null);
        if (task != null) task.cancel();
        task = null;
    }

    private void tick() {
        if (tracks.isEmpty()) {
            if (task != null) task.cancel();
            task = null;
            return;
        }
        long now = System.currentTimeMillis();
        for (Map.Entry<UUID, Track> e : List.copyOf(tracks.entrySet())) {
            Player p = Bukkit.getPlayer(e.getKey());
            Track t = e.getValue();
            if (p == null) {
                stop(e.getKey(), null);
                continue;
            }
            if (!t.stillThere.getAsBoolean()) {
                stop(p.getUniqueId(), "§c" + t.name + " §cnão está mais lá.");
                continue;
            }
            if (!t.world.equals(p.getWorld().getUID())) {
                stop(p.getUniqueId(), "§7Localização cancelada (você mudou de dimensão).");
                continue;
            }
            if (now > t.until) {
                stop(p.getUniqueId(), "§7A localização acabou.");
                continue;
            }
            Location l = p.getLocation();
            double dx = t.x + 0.5 - l.getX(), dz = t.z + 0.5 - l.getZ();
            double dist = Math.sqrt(dx * dx + dz * dz);
            int dy = t.y - l.getBlockY();
            if (dist <= 1.5 && Math.abs(dy) <= 2) {
                stop(p.getUniqueId(), "§aVocê chegou: §f" + t.name + "§a.");
                continue;
            }
            String height = dy >= 3 ? " §7(" + dy + " acima)" : dy <= -3 ? " §7(" + (-dy) + " abaixo)" : "";
            p.sendActionBar(txt("§f" + (int) Math.round(dist) + " blocos " + arrow(l, dx, dz) + height
                + " §7; digite C ou Cancelar no chat para cancelar"));
        }
    }

    private void stop(UUID id, String message) {
        Track t = tracks.remove(id);
        if (t == null) return;
        if (t.glow != null) t.glow.remove();
        Player p = Bukkit.getPlayer(id);
        if (p != null && message != null) {
            p.sendActionBar(Component.empty());
            p.sendMessage(txt(message));
        }
    }

    private static String arrow(Location l, double dx, double dz) {
        double target = Math.toDegrees(Math.atan2(-dx, dz));
        double rel = ((target - l.getYaw()) % 360 + 540) % 360 - 180;
        String[] arrows = {"↑", "↗", "→", "↘", "↓", "↙", "←", "↖"};
        int i = (int) Math.round(rel / 45.0);
        return arrows[((i % 8) + 8) % 8];
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        if (!tracks.containsKey(id)) return;
        String text = PlainTextComponentSerializer.plainText().serialize(e.message()).trim();
        if (!text.equalsIgnoreCase("c") && !text.equalsIgnoreCase("cancelar")) return;
        e.setCancelled(true);
        Bukkit.getScheduler().runTask(plugin, () -> stop(id, "§7Localização cancelada."));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        stop(e.getPlayer().getUniqueId(), null);
    }

    private static Component txt(String legacy) {
        return LegacyComponentSerializer.legacySection().deserialize(legacy);
    }
}
