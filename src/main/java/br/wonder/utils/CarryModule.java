package br.wonder.utils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.inventory.EquipmentSlotGroup;
import com.destroystokyo.paper.event.player.PlayerJumpEvent;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.Chest;
import org.bukkit.block.Container;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.loot.LootTable;
import org.bukkit.loot.Lootable;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

/**
 * Carrying chests: sneaking and breaking a chest, trapped chest, barrel or copper chest with a
 * Silk Touch tool puts it in the inventory with everything inside. While it's in the inventory the
 * player is slowed down, can only carry one, and can't drop it or put it in any container: the only
 * way to let go is placing it back on the ground, which puts everything back.
 *
 * Only picking up is switched by the config; everything that protects a chest already being
 * carried (placing it back, no dropping, no containers) always works, so nothing gets lost.
 */
final class CarryModule implements Listener {

    private static final int SLOW_TICKS = 40;

    private final Plugin plugin;
    /** Item data: the contents (bytes), a random id so two never stack, name and loot table of the block. */
    private final NamespacedKey keyItems, keyId, keyName, keyLoot, keySeed, keyType, keyJump;
    /** Who is slowed down by us right now. */
    private final Set<UUID> slowed = new HashSet<>();
    private boolean enabled = true;
    private int slowLevel = 3;
    private boolean copper = true;
    private BukkitTask task;

    CarryModule(Plugin plugin) {
        this.plugin = plugin;
        keyItems = new NamespacedKey(plugin, "bau_carregado");
        keyId = new NamespacedKey(plugin, "bau_carregado_id");
        keyName = new NamespacedKey(plugin, "bau_carregado_nome");
        keyLoot = new NamespacedKey(plugin, "bau_carregado_loot");
        keySeed = new NamespacedKey(plugin, "bau_carregado_semente");
        keyType = new NamespacedKey(plugin, "bau_carregado_tipo");
        keyJump = new NamespacedKey(plugin, "bau_carregado_sem_pulo");
    }

    void configure(boolean enabled, int slowLevel, boolean copper) {
        this.enabled = enabled;
        this.slowLevel = slowLevel;
        this.copper = copper;
        if (task == null) task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 10L);
    }

    void stop() {
        if (task != null) task.cancel();
        task = null;
        for (UUID id : slowed) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) unslow(p);
        }
        slowed.clear();
    }

    // ------------------------------------------------------------------ which blocks

    private boolean carriable(Material m) {
        return switch (m) {
            case CHEST, TRAPPED_CHEST, BARREL -> true;
            case COPPER_CHEST, EXPOSED_COPPER_CHEST, WEATHERED_COPPER_CHEST, OXIDIZED_COPPER_CHEST,
                 WAXED_COPPER_CHEST, WAXED_EXPOSED_COPPER_CHEST, WAXED_WEATHERED_COPPER_CHEST,
                 WAXED_OXIDIZED_COPPER_CHEST -> copper;
            default -> false;
        };
    }

    private static String nameOf(Material m) {
        return switch (m) {
            case BARREL -> "Barril";
            case TRAPPED_CHEST -> "Baú com armadilha";
            case CHEST -> "Baú";
            default -> "Baú de cobre";
        };
    }

    boolean isCarried(ItemStack it) {
        if (it == null || it.getType().isAir() || !it.hasItemMeta()) return false;
        return it.getItemMeta().getPersistentDataContainer().has(keyItems, PersistentDataType.BYTE_ARRAY);
    }

    /** Anything carried in the inventory, the off hand or the cursor. */
    private boolean carrying(Player p) {
        for (ItemStack it : p.getInventory().getContents()) if (isCarried(it)) return true;
        return isCarried(p.getItemOnCursor());
    }

    // ------------------------------------------------------------------ picking up

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreakCheck(BlockBreakEvent e) {
        if (!wants(e)) return;
        Player p = e.getPlayer();
        if (carrying(p)) {
            e.setCancelled(true);
            bar(p, "§cVocê já está carregando um baú. Coloque ele no chão primeiro.");
            return;
        }
        if (p.getInventory().firstEmpty() < 0) {
            e.setCancelled(true);
            bar(p, "§cLibere um espaço no inventário pra pegar o " + nameOf(e.getBlock().getType()).toLowerCase() + ".");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (!wants(e)) return;
        Player p = e.getPlayer();
        if (carrying(p) || p.getInventory().firstEmpty() < 0) return; // checked above; another plugin un-cancelled it
        Block b = e.getBlock();
        BlockState state = b.getState();
        Inventory live = blockInventory(state);
        if (live == null) return;
        ItemStack[] contents = live.getContents();
        ItemStack item = pack(b.getType(), contents, state);
        // empty it before the block goes away, so nothing spills
        live.clear();
        e.setDropItems(false);
        p.getInventory().addItem(item);
        slow(p);
        p.playSound(p, Sound.ITEM_ARMOR_EQUIP_LEATHER, 1f, 0.8f);
        bar(p, "§eCarregando " + nameOf(b.getType()).toLowerCase() + ". §7Coloque no chão pra soltar.");
    }

    private boolean wants(BlockBreakEvent e) {
        if (!enabled || !carriable(e.getBlock().getType())) return false;
        Player p = e.getPlayer();
        if (!p.isSneaking()) return false;
        ItemStack tool = p.getInventory().getItemInMainHand();
        if (tool.getType().isAir() || tool.getEnchantmentLevel(Enchantment.SILK_TOUCH) == 0) return false;
        // an empty one just breaks and drops like always
        Inventory inv = blockInventory(e.getBlock().getState());
        return inv != null && !inv.isEmpty();
    }

    /** Just this block's part of a double chest; a barrel's whole inventory. */
    private static Inventory blockInventory(BlockState state) {
        if (state instanceof Chest c) return c.getBlockInventory();
        if (state instanceof Container c) return c.getInventory();
        return null;
    }

    private ItemStack pack(Material type, ItemStack[] contents, BlockState state) {
        ItemStack[] safe = new ItemStack[contents.length];
        int stacks = 0, total = 0;
        for (int i = 0; i < contents.length; i++) {
            ItemStack it = contents[i];
            if (it == null || it.getType().isAir()) {
                safe[i] = ItemStack.empty();
                continue;
            }
            safe[i] = it;
            stacks++;
            total += it.getAmount();
        }
        ItemStack item = new ItemStack(type);
        ItemMeta meta = item.getItemMeta();
        meta.itemName(txt("§e" + nameOf(type) + " carregado"));
        List<Component> lore = new ArrayList<>();
        lore.add(txt(stacks == 0 ? "§7Vazio" : "§7Dentro: §f" + total + " §7itens em §f" + stacks + " §7pilhas"));
        lore.add(txt("§7Coloque no chão pra soltar."));
        meta.lore(lore);
        meta.setEnchantmentGlintOverride(true);
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.set(keyItems, PersistentDataType.BYTE_ARRAY, ItemStack.serializeItemsAsBytes(safe));
        pdc.set(keyId, PersistentDataType.STRING, UUID.randomUUID().toString());
        pdc.set(keyType, PersistentDataType.STRING, type.name());
        if (state instanceof org.bukkit.Nameable n && n.customName() != null) {
            pdc.set(keyName, PersistentDataType.STRING, GsonComponentSerializer.gson().serialize(n.customName()));
        }
        if (state instanceof Lootable l && l.getLootTable() != null) {
            pdc.set(keyLoot, PersistentDataType.STRING, l.getLootTable().getKey().toString());
            pdc.set(keySeed, PersistentDataType.LONG, l.getSeed());
        }
        item.setItemMeta(meta);
        return item;
    }

    // ------------------------------------------------------------------ putting down

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        ItemStack hand = e.getItemInHand();
        if (!isCarried(hand)) return;
        unpack(hand, e.getBlockPlaced());
        Player p = e.getPlayer();
        p.playSound(p, Sound.BLOCK_WOOD_PLACE, 1f, 0.8f);
        // creative doesn't use up the item: take it away, or the contents would be copied
        if (p.getGameMode() == GameMode.CREATIVE && e.getHand() != null && p.isOnline()) {
            EquipmentSlot slot = e.getHand();
            Bukkit.getScheduler().runTask(plugin, () -> {
                ItemStack still = p.getInventory().getItem(slot);
                if (isCarried(still)) p.getInventory().setItem(slot, null);
            });
        }
        // the item leaves the hand after this event
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.isOnline() && !carrying(p)) unslow(p);
        });
    }

    /** Puts the contents, name and loot table back into the block. */
    private void unpack(ItemStack item, Block b) {
        PersistentDataContainer pdc = item.getItemMeta().getPersistentDataContainer();
        byte[] bytes = pdc.get(keyItems, PersistentDataType.BYTE_ARRAY);
        ItemStack[] contents = bytes == null ? new ItemStack[0] : ItemStack.deserializeItemsFromBytes(bytes);
        BlockState state = b.getState();
        boolean changed = false;
        String name = pdc.get(keyName, PersistentDataType.STRING);
        if (name != null && state instanceof org.bukkit.Nameable n) {
            n.customName(GsonComponentSerializer.gson().deserialize(name));
            changed = true;
        }
        String loot = pdc.get(keyLoot, PersistentDataType.STRING);
        if (loot != null && state instanceof Lootable l) {
            NamespacedKey key = NamespacedKey.fromString(loot);
            LootTable table = key == null ? null : Bukkit.getLootTable(key);
            if (table != null) {
                Long seed = pdc.get(keySeed, PersistentDataType.LONG);
                l.setLootTable(table, seed == null ? 0L : seed);
                changed = true;
            }
        }
        if (changed) state.update(true, false);
        Inventory live = blockInventory(b.getState());
        if (live == null) return;
        ItemStack[] put = new ItemStack[live.getSize()];
        List<ItemStack> extra = new ArrayList<>();
        for (int i = 0; i < contents.length; i++) {
            ItemStack it = contents[i];
            if (it == null || it.getType().isAir()) continue;
            if (i < put.length) put[i] = it;
            else extra.add(it);
        }
        live.setContents(put);
        // never expected (same block type), but nothing is ever thrown away
        for (ItemStack it : extra) {
            for (ItemStack over : live.addItem(it).values()) b.getWorld().dropItemNaturally(b.getLocation().add(0.5, 1, 0.5), over);
        }
    }

    // ------------------------------------------------------------------ never dropped, never stored

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrop(PlayerDropItemEvent e) {
        if (!isCarried(e.getItemDrop().getItemStack())) return;
        e.setCancelled(true);
        bar(e.getPlayer(), "§cNão dá pra jogar o baú fora. Coloque no chão se quiser soltar.");
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        Inventory top = e.getView().getTopInventory();
        Inventory clicked = e.getClickedInventory();
        ItemStack cursor = e.getCursor();
        ItemStack current = e.getCurrentItem();
        boolean inTop = clicked != null && clicked.equals(top);
        boolean ownView = top.getType() == InventoryType.CRAFTING; // just the player's own inventory

        // dropping from the inventory screen
        if ((e.getAction() == InventoryAction.DROP_ALL_SLOT || e.getAction() == InventoryAction.DROP_ONE_SLOT) && isCarried(current)
            || (e.getAction() == InventoryAction.DROP_ALL_CURSOR || e.getAction() == InventoryAction.DROP_ONE_CURSOR) && isCarried(cursor)) {
            deny(e, p, "§cNão dá pra jogar o baú fora. Coloque no chão se quiser soltar.");
            return;
        }
        // into a bundle, or a bundle grabbing it
        if (isCarried(cursor) && isBundle(current) || isCarried(current) && isBundle(cursor)) {
            deny(e, p, "§cO baú carregado não entra em nenhum container.");
            return;
        }
        if (inTop) {
            // putting it into the open container (or the 2x2 crafting grid)
            if (isCarried(cursor)) {
                deny(e, p, "§cO baú carregado não entra em nenhum container.");
                return;
            }
            if (e.getClick() == ClickType.NUMBER_KEY && isCarried(p.getInventory().getItem(e.getHotbarButton()))
                || e.getClick() == ClickType.SWAP_OFFHAND && isCarried(p.getInventory().getItemInOffHand())) {
                deny(e, p, "§cO baú carregado não entra em nenhum container.");
                return;
            }
            // taking a second one out of a container
            if (isCarried(current) && carrying(p)) {
                deny(e, p, "§cVocê já está carregando um baú. Coloque ele no chão primeiro.");
                return;
            }
        } else if (!ownView && e.isShiftClick() && isCarried(current)) {
            deny(e, p, "§cO baú carregado não entra em nenhum container.");
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onDrag(InventoryDragEvent e) {
        if (!isCarried(e.getOldCursor())) return;
        int topSize = e.getView().getTopInventory().getSize();
        for (int raw : e.getRawSlots()) {
            if (raw < topSize) {
                e.setCancelled(true);
                if (e.getWhoClicked() instanceof Player p) bar(p, "§cO baú carregado não entra em nenhum container.");
                return;
            }
        }
    }

    private void deny(InventoryClickEvent e, Player p, String msg) {
        e.setCancelled(true);
        bar(p, msg);
    }

    private static boolean isBundle(ItemStack it) {
        return it != null && it.getType().name().endsWith("BUNDLE");
    }

    /** Item frames, allays, donkeys, armor stands... */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onEntity(PlayerInteractEntityEvent e) {
        ItemStack hand = e.getHand() == EquipmentSlot.OFF_HAND
            ? e.getPlayer().getInventory().getItemInOffHand() : e.getPlayer().getInventory().getItemInMainHand();
        if (!isCarried(hand)) return;
        e.setCancelled(true);
        bar(e.getPlayer(), "§cO baú carregado não entra em nenhum container.");
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onEntityAt(PlayerInteractAtEntityEvent e) {
        onEntity(e);
    }

    /** Decorated pots and shelves take the held item with a right click. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onUse(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null || !isCarried(e.getItem())) return;
        Material m = e.getClickedBlock().getType();
        if (m == Material.DECORATED_POT || m.name().endsWith("_SHELF")) {
            e.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
        }
    }

    /** One that ended up on the ground (a grave that ran out, say) can't burn, blow up or vanish... */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpawn(ItemSpawnEvent e) {
        if (!isCarried(e.getEntity().getItemStack())) return;
        Item item = e.getEntity();
        item.setInvulnerable(true);
        item.setUnlimitedLifetime(true);
    }

    /** ...can't be picked up by someone already carrying one... */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) {
        if (!isCarried(e.getItem().getItemStack())) return;
        if (!(e.getEntity() instanceof Player p) || carrying(p)) e.setCancelled(true);
    }

    /** ...and no hopper takes it. */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onHopper(InventoryPickupItemEvent e) {
        if (isCarried(e.getItem().getItemStack())) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ dying

    /** Before the tombs: a carried chest goes back on the ground as a block where the player died. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent e) {
        if (e.getKeepInventory()) return;
        Player p = e.getPlayer();
        for (Iterator<ItemStack> it = e.getDrops().iterator(); it.hasNext(); ) {
            ItemStack d = it.next();
            if (!isCarried(d)) continue;
            Block spot = findSpot(p.getLocation().getBlock());
            if (spot == null || !placeAt(p, spot, d)) continue; // tomb or ground, still protected
            it.remove();
            p.sendMessage(txt("§e[Baú] §fO " + nameOf(d.getType()).toLowerCase() + " que você carregava ficou em §e"
                + spot.getX() + " " + spot.getY() + " " + spot.getZ() + "§f, com tudo dentro."));
        }
        slowed.remove(p.getUniqueId());
    }

    private static Block findSpot(Block b) {
        World w = b.getWorld();
        int max = w.getMaxHeight() - 1;
        if (b.getY() < w.getMinHeight()) return null; // the void
        while (b.getType() == Material.LAVA && b.getY() < max) b = b.getRelative(0, 1, 0);
        for (int up = 0; up <= 6 && b.getY() + up <= max; up++) {
            Block c = b.getRelative(0, up, 0);
            if (free(c)) return c;
        }
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            Block c = b.getRelative(dx, 0, dz);
            if (free(c)) return c;
        }
        return null;
    }

    private static boolean free(Block b) {
        Material m = b.getType();
        return m.isAir() || m == Material.WATER || (b.isReplaceable() && m != Material.LAVA);
    }

    /** Same check as the tombs: only where the player could place a block themselves. */
    private boolean placeAt(Player p, Block spot, ItemStack item) {
        if (!spot.getWorld().getWorldBorder().isInside(spot.getLocation())) return false;
        if (GravesModule.underSpawnProtection(p, spot)) return false;
        String typeName = item.getItemMeta().getPersistentDataContainer().get(keyType, PersistentDataType.STRING);
        Material type = typeName == null ? item.getType() : Material.matchMaterial(typeName);
        if (type == null) type = item.getType();
        BlockState before = spot.getState();
        boolean water = spot.getType() == Material.WATER;
        spot.setType(type, false);
        if (spot.getBlockData() instanceof Directional d) {
            BlockFace face = p.getFacing().getOppositeFace();
            if (d.getFaces().contains(face)) {
                d.setFacing(face);
                spot.setBlockData(d, false);
            }
        }
        if (water && spot.getBlockData() instanceof Waterlogged wl) {
            wl.setWaterlogged(true);
            spot.setBlockData(wl, false);
        }
        BlockPlaceEvent test = new BlockPlaceEvent(spot, before, spot.getRelative(BlockFace.DOWN), item, p, true, EquipmentSlot.HAND);
        Bukkit.getPluginManager().callEvent(test);
        if (test.isCancelled() || !test.canBuild()) {
            before.update(true, false);
            return false;
        }
        // onPlace already put things back if the test event reached it; do it here only if not
        Inventory live = blockInventory(spot.getState());
        if (live != null && live.isEmpty()) unpack(item, spot);
        return true;
    }

    // ------------------------------------------------------------------ slowness

    private void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (carrying(p)) slow(p);
            else if (slowed.contains(p.getUniqueId())) unslow(p);
        }
    }

    private void slow(Player p) {
        AttributeInstance jump = p.getAttribute(Attribute.JUMP_STRENGTH);
        if (jump != null && jump.getModifier(keyJump) == null) {
            jump.addTransientModifier(new AttributeModifier(keyJump, -1.0, AttributeModifier.Operation.MULTIPLY_SCALAR_1,
                EquipmentSlotGroup.ANY));
        }
        int amp = Math.max(0, slowLevel - 1);
        PotionEffect now = p.getPotionEffect(PotionEffectType.SLOWNESS);
        // a stronger or longer slowness from somewhere else stays
        if (now != null && (now.getAmplifier() > amp || now.getDuration() > SLOW_TICKS && !slowed.contains(p.getUniqueId()))) return;
        p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, SLOW_TICKS, amp, false, false, true));
        slowed.add(p.getUniqueId());
    }

    private void unslow(Player p) {
        slowed.remove(p.getUniqueId());
        AttributeInstance jump = p.getAttribute(Attribute.JUMP_STRENGTH);
        if (jump != null) jump.removeModifier(keyJump);
        PotionEffect now = p.getPotionEffect(PotionEffectType.SLOWNESS);
        if (now != null && now.getAmplifier() == Math.max(0, slowLevel - 1) && now.getDuration() <= SLOW_TICKS) {
            p.removePotionEffect(PotionEffectType.SLOWNESS);
        }
    }

    /** Bedrock ignores the jump attribute, so the jump itself is undone there. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onJump(PlayerJumpEvent e) {
        if (slowed.contains(e.getPlayer().getUniqueId()) || carrying(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        slowed.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ text

    private static void bar(Player p, String legacy) {
        p.sendActionBar(txt(legacy));
    }

    private static Component txt(String legacy) {
        return LegacyComponentSerializer.legacySection().deserialize(legacy).decoration(TextDecoration.ITALIC, false);
    }
}
