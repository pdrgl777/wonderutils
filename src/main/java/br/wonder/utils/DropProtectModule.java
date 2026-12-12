package br.wonder.utils;

import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.Plugin;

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

    /** The slot an item was last picked up from onto the cursor, in which screen. */
    private record Pick(InventoryView view, int rawSlot) {}

    private final Plugin plugin;
    private final Map<UUID, Pending> pending = new HashMap<>();
    /** Inventory drops that were just confirmed at the click, so the drop event lets them through. */
    private final Map<UUID, Material> approved = new HashMap<>();
    private final Map<UUID, Pick> picks = new HashMap<>();
    private final List<Pattern> patterns = new ArrayList<>();
    private boolean enabled = true;
    private boolean bows = true;
    private int bowMoreThan = 2;
    private boolean tools = true;
    private int toolMoreThan = 3;
    private boolean renamed = true;
    private long windowMs = 3000;
    private String message = "§e⚠ Item valioso! Drope de novo em {segundos}s para confirmar";

    DropProtectModule(Plugin plugin) {
        this.plugin = plugin;
    }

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
        approved.clear();
        picks.clear();
    }

    /**
     * Dropping from an open inventory (Q or Ctrl+Q over a slot, or clicking outside the window
     * with an item on the cursor). This has to be stopped here, at the click: by the time the
     * drop event fires the item has already left its slot, and cancelling the drop then makes the
     * server push it into the first free slot, or lose it for good if the inventory is full.
     * Cancelling the click instead leaves the item exactly where it was.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInventoryDrop(InventoryClickEvent event) {
        if (!enabled || event instanceof InventoryCreativeEvent) return;
        if (!(event.getWhoClicked() instanceof Player player)) return;
        ItemStack item = switch (event.getAction()) {
            case DROP_ALL_SLOT, DROP_ONE_SLOT -> event.getCurrentItem();
            case DROP_ALL_CURSOR, DROP_ONE_CURSOR -> event.getCursor();
            default -> null;
        };
        if (item == null || item.getType().isAir() || !isValuable(item)) return;

        if (confirm(player, item.getType())) {
            // confirmed: let the drop event that this click causes go through
            UUID id = player.getUniqueId();
            approved.put(id, item.getType());
            Bukkit.getScheduler().runTask(plugin, () -> approved.remove(id));
            return;
        }
        event.setCancelled(true);
        boolean fromCursor = event.getAction() == InventoryAction.DROP_ALL_CURSOR
            || event.getAction() == InventoryAction.DROP_ONE_CURSOR;
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (fromCursor) returnCursor(player);
            player.updateInventory();
        });
    }

    /**
     * Remembers where the item on the cursor came from. Bedrock touch screens (through Geyser)
     * drop by picking the item up and then "clicking outside", so a cancelled drop leaves the item
     * on the cursor; when the screen closes the server would push it into another slot, or onto
     * the ground with a full inventory. Knowing the slot lets it go straight back.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        switch (event.getAction()) {
            case PICKUP_ALL, PICKUP_HALF, PICKUP_ONE, PICKUP_SOME, SWAP_WITH_CURSOR ->
                picks.put(player.getUniqueId(), new Pick(event.getView(), event.getRawSlot()));
            default -> { }
        }
    }

    /** Puts the cursor item back in the slot it was picked from, if that slot can take it. */
    private void returnCursor(Player player) {
        if (!player.isOnline()) return;
        InventoryView view = player.getOpenInventory();
        ItemStack cursor = view.getCursor();
        Pick pick = picks.get(player.getUniqueId());
        if (cursor == null || cursor.getType().isAir() || pick == null || pick.view() != view) return;
        if (pick.rawSlot() < 0 || pick.rawSlot() >= view.countSlots()) return;
        ItemStack there = view.getItem(pick.rawSlot());
        if (there == null || there.getType().isAir()) {
            view.setItem(pick.rawSlot(), cursor);
        } else if (there.isSimilar(cursor) && there.getAmount() + cursor.getAmount() <= there.getMaxStackSize()) {
            there.setAmount(there.getAmount() + cursor.getAmount());
            view.setItem(pick.rawSlot(), there);
        } else {
            return; // the slot got something else meanwhile: leave it on the cursor, like vanilla
        }
        view.setCursor(null);
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        picks.remove(event.getPlayer().getUniqueId());
    }

    /** Every other drop: mostly Q with the item in hand, outside any inventory screen. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        if (!enabled) return;
        ItemStack item = event.getItemDrop().getItemStack();
        if (item == null || !isValuable(item)) return;
        Player player = event.getPlayer();
        if (approved.remove(player.getUniqueId(), item.getType())) return;

        // Cancelling gives the item back with addItem. Without room for it (closing the
        // inventory with a full backpack, for example) it would vanish, so then let it drop.
        if (!hasRoomFor(player.getInventory(), item)) return;
        if (!confirm(player, item.getType())) event.setCancelled(true);
    }

    /** True for the second drop of the same item within the time window; otherwise warns and arms. */
    private boolean confirm(Player player, Material type) {
        UUID id = player.getUniqueId();
        long now = System.currentTimeMillis();
        Pending p = pending.get(id);
        if (p != null && p.type() == type && now <= p.until()) {
            pending.remove(id);
            return true;
        }
        pending.put(id, new Pending(type, now + windowMs));
        long seconds = Math.max(1, Math.round(windowMs / 1000.0));
        player.sendActionBar(LegacyComponentSerializer.legacySection()
            .deserialize(message.replace("{segundos}", String.valueOf(seconds))));
        return false;
    }

    private static boolean hasRoomFor(PlayerInventory inv, ItemStack item) {
        int need = item.getAmount();
        for (ItemStack s : inv.getStorageContents()) {
            if (s == null || s.getType().isAir()) need -= item.getMaxStackSize();
            else if (s.isSimilar(item)) need -= Math.max(0, s.getMaxStackSize() - s.getAmount());
            if (need <= 0) return true;
        }
        return false;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        pending.remove(event.getPlayer().getUniqueId());
        approved.remove(event.getPlayer().getUniqueId());
        picks.remove(event.getPlayer().getUniqueId());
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
