package br.wonder.utils;

import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.block.BlockState;
import org.bukkit.block.ShulkerBox;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MenuType;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

/**
 * Portable utility blocks: right-click the item in the air (or right-click it inside your
 * own inventory, Java only) to use it without placing it.
 *
 * Shulker boxes are the delicate part. The rules that keep them dupe-proof:
 *  - the shulker item in the player's inventory is the only source of truth: every change in
 *    the open screen is written into it on the next tick, and immediately when the screen closes
 *    (closing also happens on disconnect, before the player is saved, and on death);
 *  - while open, the shulker is tagged with a random session id and any click that would move,
 *    drop or swap it is cancelled;
 *  - the screen is a real shulker box menu, so the game itself refuses shulkers inside it
 *    (and we refuse them too, just in case).
 */
final class PortableModule implements Listener {

    enum Kind { SHULKER, ENDER_CHEST, CRAFTING, ENCHANTING, ANVIL, GRINDSTONE, STONECUTTER, SMITHING, CARTOGRAPHY, LOOM }

    private static final Map<String, Kind> BY_MATERIAL = new HashMap<>();
    static {
        BY_MATERIAL.put("ENDER_CHEST", Kind.ENDER_CHEST);
        BY_MATERIAL.put("CRAFTING_TABLE", Kind.CRAFTING);
        BY_MATERIAL.put("ENCHANTING_TABLE", Kind.ENCHANTING);
        BY_MATERIAL.put("ANVIL", Kind.ANVIL);
        BY_MATERIAL.put("CHIPPED_ANVIL", Kind.ANVIL);
        BY_MATERIAL.put("DAMAGED_ANVIL", Kind.ANVIL);
        BY_MATERIAL.put("GRINDSTONE", Kind.GRINDSTONE);
        BY_MATERIAL.put("STONECUTTER", Kind.STONECUTTER);
        BY_MATERIAL.put("SMITHING_TABLE", Kind.SMITHING);
        BY_MATERIAL.put("CARTOGRAPHY_TABLE", Kind.CARTOGRAPHY);
        BY_MATERIAL.put("LOOM", Kind.LOOM);
    }

    /** One open shulker. Also the holder of its screen, so we can recognise the screen in events. */
    static final class Session implements InventoryHolder {
        final Player player;
        final int slot;
        final String id = UUID.randomUUID().toString();
        Inventory inventory;
        boolean flushQueued;
        boolean ended;

        Session(Player player, int slot) {
            this.player = player;
            this.slot = slot;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private final Plugin plugin;
    private final NamespacedKey sessionKey;
    private final Map<UUID, Session> sessions = new HashMap<>();
    private final EnumSet<Kind> enabledKinds = EnumSet.noneOf(Kind.class);
    private boolean enabled;
    private boolean fromAir;
    private boolean fromInventory;

    PortableModule(Plugin plugin) {
        this.plugin = plugin;
        this.sessionKey = new NamespacedKey(plugin, "shulker_aberta");
    }

    void configure(boolean enabled, boolean fromAir, boolean fromInventory, Map<Kind, Boolean> kinds) {
        this.enabled = enabled;
        this.fromAir = fromAir;
        this.fromInventory = fromInventory;
        enabledKinds.clear();
        for (Map.Entry<Kind, Boolean> e : kinds.entrySet()) {
            if (e.getValue()) enabledKinds.add(e.getKey());
        }
    }

    // ------------------------------------------------------------------ opening

    static Kind kindOf(ItemStack item) {
        if (item == null || item.getType().isAir()) return null;
        String name = item.getType().name();
        if (name.endsWith("SHULKER_BOX")) return Kind.SHULKER;
        return BY_MATERIAL.get(name);
    }

    private static boolean isShulker(ItemStack item) {
        return item != null && item.getType().name().endsWith("SHULKER_BOX");
    }

    /** Right-click in the air with the block in the main hand. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent e) {
        if (!enabled || !fromAir) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR || e.getHand() != EquipmentSlot.HAND) return;
        if (e.useItemInHand() == Event.Result.DENY) return;
        Player p = e.getPlayer();
        int slot = p.getInventory().getHeldItemSlot();
        ItemStack item = p.getInventory().getItem(slot);
        Kind kind = kindOf(item);
        if (kind == null || !enabledKinds.contains(kind)) return;
        if (open(p, kind, item, slot)) e.setUseItemInHand(Event.Result.DENY);
    }

    /** Right-click the block inside your own inventory screen, with nothing on the cursor (Java). */
    private boolean tryOpenFromInventory(InventoryClickEvent e, Player p) {
        if (!enabled || !fromInventory) return false;
        if (e.getView().getTopInventory().getType() != InventoryType.CRAFTING) return false;
        if (e.getClick() != ClickType.RIGHT || p.getGameMode() == GameMode.CREATIVE) return false;
        if (!(e.getClickedInventory() instanceof PlayerInventory)) return false;
        ItemStack cursor = e.getCursor();
        if (cursor != null && !cursor.getType().isAir()) return false;
        Kind kind = kindOf(e.getCurrentItem());
        if (kind == null || !enabledKinds.contains(kind)) return false;

        e.setCancelled(true);
        int slot = e.getSlot();
        // A screen can't be opened from inside a click event: do it on the next tick,
        // re-reading the slot in case something changed in between.
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!p.isOnline()) return;
            ItemStack item = p.getInventory().getItem(slot);
            if (kindOf(item) == kind) open(p, kind, item, slot);
        });
        return true;
    }

    private boolean open(Player p, Kind kind, ItemStack item, int slot) {
        if (sessions.containsKey(p.getUniqueId())) return false;
        switch (kind) {
            case SHULKER:
                return openShulker(p, item, slot);
            case ENDER_CHEST:
                p.openInventory(p.getEnderChest());
                p.playSound(p.getLocation(), Sound.BLOCK_ENDER_CHEST_OPEN, 0.5f, 1.0f);
                return true;
            case CRAFTING:
                return show(p, MenuType.CRAFTING.create(p));
            case ENCHANTING:
                return show(p, MenuType.ENCHANTMENT.create(p));
            case ANVIL:
                return show(p, MenuType.ANVIL.create(p));
            case GRINDSTONE:
                return show(p, MenuType.GRINDSTONE.create(p));
            case STONECUTTER:
                return show(p, MenuType.STONECUTTER.create(p));
            case SMITHING:
                return show(p, MenuType.SMITHING.create(p));
            case CARTOGRAPHY:
                return show(p, MenuType.CARTOGRAPHY_TABLE.create(p));
            case LOOM:
                return show(p, MenuType.LOOM.create(p));
            default:
                return false;
        }
    }

    private static boolean show(Player p, InventoryView view) {
        if (view == null) return false;
        p.openInventory(view);
        return true;
    }

    // ------------------------------------------------------------------ shulker sessions

    private boolean openShulker(Player p, ItemStack item, int slot) {
        if (item.getAmount() != 1) return false;
        ItemMeta meta = item.getItemMeta();
        if (!(meta instanceof BlockStateMeta bsm)) return false;
        BlockState state = bsm.getBlockState();
        if (!(state instanceof ShulkerBox box)) return false;

        Session s = new Session(p, slot);
        Component title = meta.hasCustomName() ? meta.customName() : Component.translatable("container.shulkerBox");
        s.inventory = Bukkit.createInventory(s, InventoryType.SHULKER_BOX, title);
        s.inventory.setContents(box.getInventory().getContents());

        // Tag the item so we can always tell exactly which shulker is open.
        meta.getPersistentDataContainer().set(sessionKey, PersistentDataType.STRING, s.id);
        item.setItemMeta(meta);
        p.getInventory().setItem(slot, item);

        sessions.put(p.getUniqueId(), s);
        if (p.openInventory(s.inventory) == null) {
            // Another plugin refused the screen: undo everything.
            sessions.remove(p.getUniqueId());
            s.ended = true;
            untag(p.getInventory().getItem(slot));
            return false;
        }
        p.playSound(p.getLocation(), Sound.BLOCK_SHULKER_BOX_OPEN, 0.5f, 1.0f);
        return true;
    }

    private static Session sessionOf(Inventory top) {
        return top != null && top.getHolder() instanceof Session s && !s.ended ? s : null;
    }

    private boolean isTheOpenShulker(ItemStack item, Session s) {
        if (item == null || !item.hasItemMeta()) return false;
        String id = item.getItemMeta().getPersistentDataContainer().get(sessionKey, PersistentDataType.STRING);
        return s.id.equals(id);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        Session s = sessionOf(e.getView().getTopInventory());
        if (s == null) {
            tryOpenFromInventory(e, p);
            return;
        }
        if (isForbidden(e, p, s)) {
            e.setCancelled(true);
            return;
        }
        queueFlush(s);
    }

    private boolean isForbidden(InventoryClickEvent e, Player p, Session s) {
        PlayerInventory inv = p.getInventory();
        // Compare by raw slot instead of by inventory object: the shulker screen is slots 0-26.
        boolean inTop = e.getClickedInventory() != null && e.getRawSlot() < s.inventory.getSize();
        boolean inBottom = e.getClickedInventory() instanceof PlayerInventory && !inTop;

        // The open shulker itself can't be touched in any way.
        if (inBottom && e.getSlot() == s.slot) return true;
        if (isTheOpenShulker(e.getCurrentItem(), s)) return true;
        if (e.getClick() == ClickType.NUMBER_KEY) {
            int button = e.getHotbarButton();
            if (button == s.slot) return true;
            ItemStack hotbar = button >= 0 ? inv.getItem(button) : null;
            if (isTheOpenShulker(hotbar, s)) return true;
            if (inTop && isShulker(hotbar)) return true;
        }
        if (e.getClick() == ClickType.SWAP_OFFHAND) {
            if (s.slot == 40) return true;
            ItemStack off = inv.getItemInOffHand();
            if (isTheOpenShulker(off, s)) return true;
            if (inTop && isShulker(off)) return true;
        }

        // No shulker goes into the shulker.
        if (inTop && isShulker(e.getCursor())) return true;
        if (inBottom && e.isShiftClick() && isShulker(e.getCurrentItem())) return true;
        if (e.getAction() == InventoryAction.COLLECT_TO_CURSOR && isShulker(e.getCursor())) return true;
        return false;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(InventoryDragEvent e) {
        Session s = sessionOf(e.getView().getTopInventory());
        if (s == null) return;
        if (isShulker(e.getOldCursor())) {
            int topSize = s.inventory.getSize();
            for (int raw : e.getRawSlots()) {
                if (raw < topSize) {
                    e.setCancelled(true);
                    return;
                }
            }
        }
        queueFlush(s);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent e) {
        Session s = sessionOf(e.getInventory());
        if (s == null) return;
        HumanEntity who = e.getPlayer();
        end(s, !who.isDead());
        if (who instanceof Player p && p.isOnline() && !p.isDead()) {
            p.playSound(p.getLocation(), Sound.BLOCK_SHULKER_BOX_CLOSE, 0.5f, 1.0f);
        }
    }

    /**
     * Death drops are taken from the inventory before the screen is closed, so the latest
     * contents are written now, at the lowest priority, before any grave/backpack plugin
     * looks at the drops.
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onDeath(PlayerDeathEvent e) {
        Session s = sessions.get(e.getPlayer().getUniqueId());
        if (s == null || s.ended) return;
        flush(s);
        ItemStack[] contents = s.inventory.getContents();
        for (ItemStack drop : e.getDrops()) {
            if (isTheOpenShulker(drop, s)) write(drop, contents);
        }
    }

    /** The death really happened (nobody cancelled it): finish the session and clean the tags. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeathDone(PlayerDeathEvent e) {
        Session s = sessions.get(e.getPlayer().getUniqueId());
        if (s == null || s.ended) return;
        for (ItemStack drop : e.getDrops()) {
            if (isTheOpenShulker(drop, s)) untag(drop);
        }
        end(s, false);
    }

    private void queueFlush(Session s) {
        if (s.flushQueued) return;
        s.flushQueued = true;
        Bukkit.getScheduler().runTask(plugin, () -> {
            s.flushQueued = false;
            if (!s.ended) flush(s);
        });
    }

    /** Writes the screen's contents into the shulker item. Returns false if the item can't be found. */
    private boolean flush(Session s) {
        PlayerInventory inv = s.player.getInventory();
        int slot = s.slot;
        ItemStack item = inv.getItem(slot);
        if (!isTheOpenShulker(item, s)) {
            // Should never happen (the item is locked), but look for it anywhere before giving up.
            slot = -1;
            ItemStack[] all = inv.getContents();
            for (int i = 0; i < all.length; i++) {
                if (isTheOpenShulker(all[i], s)) {
                    slot = i;
                    item = all[i];
                    break;
                }
            }
            if (slot < 0) {
                plugin.getLogger().warning("Shulker aberta de " + s.player.getName() + " sumiu do inventário; fechando a tela.");
                s.inventory.clear();
                end(s, false);
                s.player.closeInventory();
                return false;
            }
        }
        write(item, s.inventory.getContents());
        inv.setItem(slot, item);
        return true;
    }

    private static void write(ItemStack item, ItemStack[] contents) {
        BlockStateMeta meta = (BlockStateMeta) item.getItemMeta();
        ShulkerBox box = (ShulkerBox) meta.getBlockState();
        box.getInventory().setContents(contents);
        meta.setBlockState(box);
        item.setItemMeta(meta);
    }

    private void untag(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return;
        ItemMeta meta = item.getItemMeta();
        if (!meta.getPersistentDataContainer().has(sessionKey)) return;
        meta.getPersistentDataContainer().remove(sessionKey);
        item.setItemMeta(meta);
    }

    /** Ends a session; with save=true the contents are written one last time first. */
    private void end(Session s, boolean save) {
        if (s.ended) return;
        if (save) flush(s);
        s.ended = true;
        sessions.remove(s.player.getUniqueId(), s);
        PlayerInventory inv = s.player.getInventory();
        ItemStack[] all = inv.getContents();
        for (int i = 0; i < all.length; i++) {
            if (isTheOpenShulker(all[i], s)) {
                untag(all[i]);
                inv.setItem(i, all[i]);
            }
        }
    }

    /** Plugin disabling or reloading: save and close every open shulker. */
    void closeAll() {
        for (Session s : sessions.values().toArray(new Session[0])) {
            end(s, true);
            s.player.closeInventory();
        }
    }
}
