package br.wonder.utils;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Asks for confirmation before dropping valuable items: the first drop is cancelled and the
 * action bar says to drop again; a second drop of the same item within a few seconds goes through.
 */
final class DropProtectModule implements Listener {

    private record Pending(Material type, long until) {}

    private final Map<UUID, Pending> pending = new HashMap<>();
    private final List<Pattern> patterns = new ArrayList<>();
    private boolean enabled = true;
    private boolean bows = true;
    private int bowMoreThan = 2;
    private boolean tools = true;
    private int toolMoreThan = 3;
    private boolean renamed = true;
    private long windowMs = 3000;
    private String message = "§e⚠ Item valioso! Drope de novo em {segundos}s para confirmar";

    void configure(boolean enabled, boolean bows, int bowMoreThan, boolean tools, int toolMoreThan, boolean renamed,
                   double seconds, String message, List<String> items) {
        this.enabled = enabled;
        this.bows = bows;
        this.bowMoreThan = bowMoreThan;
        this.tools = tools;
        this.toolMoreThan = toolMoreThan;
        this.renamed = renamed;
        this.windowMs = Math.max(500, Math.round(seconds * 1000));
        if (message != null && !message.isBlank()) this.message = message.replace('&', '§');
        patterns.clear();
        for (String raw : items) {
            String glob = raw.trim().toUpperCase(Locale.ROOT).replace("MINECRAFT:", "");
            if (glob.isEmpty()) continue;
            // "*_SHULKER_BOX" / "NETHERITE_*" style wildcards
            patterns.add(Pattern.compile(Pattern.quote(glob).replace("*", "\\E.*\\Q")));
        }
        pending.clear();
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        if (!enabled) return;
        ItemStack item = event.getItemDrop().getItemStack();
        if (item == null || !isValuable(item)) return;

        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        long now = System.currentTimeMillis();
        Pending p = pending.get(id);
        if (p != null && p.type() == item.getType() && now <= p.until()) {
            pending.remove(id); // second drop: confirmed
            return;
        }
        event.setCancelled(true);
        pending.put(id, new Pending(item.getType(), now + windowMs));
        long seconds = Math.max(1, Math.round(windowMs / 1000.0));
        player.sendActionBar(message.replace("{segundos}", String.valueOf(seconds)));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        pending.remove(event.getPlayer().getUniqueId());
    }

    private boolean isValuable(ItemStack item) {
        Material type = item.getType();
        String name = type.name();
        for (Pattern p : patterns) {
            if (p.matcher(name).matches()) return true;
        }
        if (bows && (name.equals("BOW") || name.equals("CROSSBOW"))) {
            return enchantCount(item) > bowMoreThan;
        }
        if (tools && isTool(name)) {
            if (name.startsWith("DIAMOND_") || name.startsWith("NETHERITE_")) return true;
            return enchantCount(item) > toolMoreThan;
        }
        return renamed && item.hasItemMeta() && item.getItemMeta().hasCustomName();
    }

    private static int enchantCount(ItemStack item) {
        return item.getEnchantments().size();
    }

    /** Pickaxes, axes, shovels, hoes, swords and spears of any material. */
    private static boolean isTool(String name) {
        return name.endsWith("_PICKAXE") || name.endsWith("_AXE") || name.endsWith("_SHOVEL")
            || name.endsWith("_HOE") || name.endsWith("_SWORD") || name.endsWith("_SPEAR");
    }
}
