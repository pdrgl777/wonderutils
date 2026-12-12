package br.wonder.utils;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * Graves: when a player dies, their items and experience go into a grave (a wall block with their
 * name over it) instead of falling on the ground. Only the owner (and OPs) can open it; the items
 * go back to the same slots. A grave disappears after some real minutes (explosions take minutes
 * off) and then drops what's left. The wall depends on how the player died.
 */
final class GravesModule implements Listener, TabExecutor {

    private static final Material[] PLAIN_WALLS = {Material.COBBLESTONE_WALL, Material.MOSSY_COBBLESTONE_WALL,
        Material.STONE_BRICK_WALL, Material.MOSSY_STONE_BRICK_WALL};

    static final class Grave {
        final UUID id;
        UUID owner;
        String ownerName;
        AlarmStore.Pos pos;
        Material wall;
        long created;
        long expires;
        int xp;
        /** Slot in the player inventory → item. Negative slots: items that weren't in a slot. */
        final Map<Integer, ItemStack> items = new LinkedHashMap<>();

        Grave(UUID id) {
            this.id = id;
        }

        int count() {
            return items.size();
        }
    }

    private final Plugin plugin;
    private final Locator locator;
    private final File file;
    private final NamespacedKey tagKey;
    private final Map<UUID, Grave> byId = new LinkedHashMap<>();
    private final Map<AlarmStore.Pos, Grave> byPos = new HashMap<>();
    private final Map<UUID, ArmorStand> tags = new HashMap<>();
    private BukkitTask saveTask, expireTask;

    private boolean enabled = true;
    private int limit = 6;
    private long lifetime = 45 * 60_000L;
    private long explosionPenalty = 5 * 60_000L;
    private int minItems = 3;

    GravesModule(Plugin plugin, Locator locator) {
        this.plugin = plugin;
        this.locator = locator;
        this.file = new File(plugin.getDataFolder(), "tumbas.yml");
        this.tagKey = new NamespacedKey(plugin, "tumba");
        load();
    }

    void configure(boolean enabled, int limit, int minutes, int explosionMinutes, int minItems) {
        this.enabled = enabled;
        this.limit = limit;
        this.lifetime = minutes * 60_000L;
        this.explosionPenalty = explosionMinutes * 60_000L;
        this.minItems = minItems;
        if (expireTask == null) {
            expireTask = Bukkit.getScheduler().runTaskTimer(plugin, this::expireDue, 200L, 200L);
            Bukkit.getScheduler().runTask(plugin, () -> {
                for (World w : Bukkit.getWorlds()) for (Chunk c : w.getLoadedChunks()) check(c);
            });
        }
    }

    void stop() {
        if (expireTask != null) expireTask.cancel();
        expireTask = null;
        for (ArmorStand a : tags.values()) a.remove();
        tags.clear();
        closeMenus();
        flush();
    }

    // ------------------------------------------------------------------ dying

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent e) {
        if (!enabled || e.getKeepInventory()) return;
        Player p = e.getPlayer();
        List<ItemStack> drops = new ArrayList<>();
        for (ItemStack it : e.getDrops()) if (it != null && !it.getType().isAir()) drops.add(it);
        if (drops.size() < minItems) return; // a couple of items: they just drop
        Location at = p.getLocation();
        EntityDamageEvent last = p.getLastDamageCause();
        EntityDamageEvent.DamageCause cause = last == null ? null : last.getCause();
        if (cause == EntityDamageEvent.DamageCause.VOID || at.getY() < at.getWorld().getMinHeight()) return;
        int active = 0;
        for (Grave g : byId.values()) if (g.owner.equals(p.getUniqueId())) active++;
        if (active >= limit) {
            p.sendMessage(txt("§c[Tumba] Você já tem " + active + " tumbas (o limite é " + limit + "). Seus itens caíram no chão."));
            return;
        }
        Block spot = findSpot(at.getBlock());
        if (spot == null) return;
        Material wall = wallFor(cause, at.getWorld());
        if (!place(p, spot, wall)) {
            p.sendMessage(txt("§6[Tumba] §fAqui é protegido, então não tem tumba: seus itens caíram no chão."));
            return;
        }

        Grave g = new Grave(UUID.randomUUID());
        g.owner = p.getUniqueId();
        g.ownerName = p.getName();
        g.created = System.currentTimeMillis();
        g.expires = g.created + lifetime;
        g.wall = wall;
        // put each dropped item back on the slot it came from
        ItemStack[] slots = p.getInventory().getContents();
        List<ItemStack> left = new ArrayList<>(drops);
        for (int i = 0; i < slots.length; i++) {
            ItemStack it = slots[i];
            if (it == null || it.getType().isAir()) continue;
            for (Iterator<ItemStack> li = left.iterator(); li.hasNext(); ) {
                ItemStack d = li.next();
                if (d.equals(it)) {
                    g.items.put(i, d.clone());
                    li.remove();
                    break;
                }
            }
        }
        int extra = -1;
        for (ItemStack d : left) g.items.put(extra--, d.clone());
        g.xp = e.getDroppedExp();
        e.getDrops().clear();
        e.setDroppedExp(0);
        g.pos = AlarmStore.Pos.of(spot);
        byId.put(g.id, g);
        byPos.put(g.pos, g);
        tag(g, spot);
        saveLater();
        p.sendMessage(txt("§6[Tumba] §fSeus itens estão numa tumba em §e" + spot.getX() + " " + spot.getY() + " "
            + spot.getZ() + "§f. Ela some em " + (lifetime / 60_000) + " minutos. §7/tumbas"));
    }

    /**
     * Puts the wall there only if the owner could place a block there themselves (spawn protection,
     * world border and protection plugins), so they can always get to it. Otherwise nothing changes.
     */
    private boolean place(Player p, Block spot, Material wall) {
        World w = spot.getWorld();
        if (!w.getWorldBorder().isInside(spot.getLocation())) return false;
        if (underSpawnProtection(p, spot)) return false;
        BlockState before = spot.getState();
        boolean water = spot.getType() == Material.WATER;
        spot.setType(wall, false);
        if (water && spot.getBlockData() instanceof Waterlogged wl) {
            wl.setWaterlogged(true);
            spot.setBlockData(wl, false);
        }
        // protection plugins (WorldGuard, GriefPrevention...) answer to a normal block place
        BlockPlaceEvent test = new BlockPlaceEvent(spot, before, spot.getRelative(BlockFace.DOWN), new ItemStack(wall), p,
            true, EquipmentSlot.HAND);
        Bukkit.getPluginManager().callEvent(test);
        if (test.isCancelled() || !test.canBuild()) {
            before.update(true, false);
            return false;
        }
        return true;
    }

    /** The same check the game does: near the world spawn only OPs can touch blocks. */
    static boolean underSpawnProtection(Player p, Block b) {
        int radius = Bukkit.getSpawnRadius();
        if (radius <= 0 || p.isOp() || Bukkit.getOperators().isEmpty()) return false;
        Location spawn = b.getWorld().getSpawnLocation();
        boolean mainWorld = b.getWorld().equals(Bukkit.getWorlds().get(0))
            || (spawn.getWorld() != null && spawn.getWorld().equals(b.getWorld()) && b.getWorld().getEnvironment() == World.Environment.NORMAL);
        if (!mainWorld) return false;
        int dx = Math.abs(b.getX() - spawn.getBlockX()), dz = Math.abs(b.getZ() - spawn.getBlockZ());
        return Math.max(dx, dz) <= radius;
    }

    /** Where the wall goes: out of lava (to the surface), out of solid blocks, never in the void. */
    private Block findSpot(Block b) {
        World w = b.getWorld();
        int max = w.getMaxHeight() - 1;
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

    private boolean free(Block c) {
        return c.getY() >= c.getWorld().getMinHeight() && c.getType() != Material.LAVA && c.isReplaceable()
            && !byPos.containsKey(AlarmStore.Pos.of(c));
    }

    private static Material wallFor(EntityDamageEvent.DamageCause cause, World w) {
        if (cause != null) switch (cause) {
            case LAVA -> { return Material.NETHER_BRICK_WALL; }
            case FIRE, FIRE_TICK, HOT_FLOOR, CAMPFIRE -> { return Material.RED_NETHER_BRICK_WALL; }
            case DROWNING -> { return Material.PRISMARINE_WALL; }
            case BLOCK_EXPLOSION, ENTITY_EXPLOSION -> { return Material.COBBLED_DEEPSLATE_WALL; }
            default -> { }
        }
        return switch (w.getEnvironment()) {
            case NETHER -> Material.BLACKSTONE_WALL;
            case THE_END -> Material.END_STONE_BRICK_WALL;
            default -> PLAIN_WALLS[ThreadLocalRandom.current().nextInt(PLAIN_WALLS.length)];
        };
    }

    // ------------------------------------------------------------------ the name over it

    private void tag(Grave g, Block b) {
        ArmorStand old = tags.remove(g.id);
        if (old != null) old.remove();
        Location at = b.getLocation().add(0.5, 1.15, 0.5);
        ArmorStand a = b.getWorld().spawn(at, ArmorStand.class, s -> {
            s.setMarker(true);
            s.setInvisible(true);
            s.setGravity(false);
            s.setInvulnerable(true);
            s.setPersistent(false);
            s.setSilent(true);
            s.customName(txt("§fTumba de §e" + g.ownerName));
            s.setCustomNameVisible(true);
            s.getPersistentDataContainer().set(tagKey, PersistentDataType.STRING, g.id.toString());
        });
        tags.put(g.id, a);
    }

    @EventHandler
    public void onChunkLoad(ChunkLoadEvent e) {
        check(e.getChunk());
    }

    /** When a chunk loads: name tags back, graves that ran out drop their items, broken ones too. */
    private void check(Chunk c) {
        if (byId.isEmpty()) return;
        UUID world = c.getWorld().getUID();
        long now = System.currentTimeMillis();
        for (Grave g : List.copyOf(byId.values())) {
            if (!g.pos.world().equals(world) || g.pos.x() >> 4 != c.getX() || g.pos.z() >> 4 != c.getZ()) continue;
            Block b = c.getWorld().getBlockAt(g.pos.x(), g.pos.y(), g.pos.z());
            if (b.getType() != g.wall || now >= g.expires) {
                remove(g, true);
                continue;
            }
            ArmorStand a = tags.get(g.id);
            if (a == null || !a.isValid()) tag(g, b);
        }
    }

    // ------------------------------------------------------------------ opening

    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent e) {
        if (e.getClickedBlock() == null) return;
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK && e.getAction() != Action.LEFT_CLICK_BLOCK) return;
        Grave g = byPos.get(AlarmStore.Pos.of(e.getClickedBlock()));
        if (g == null) return;
        e.setCancelled(true);
        if (e.getHand() == EquipmentSlot.OFF_HAND) return;
        Player p = e.getPlayer();
        boolean owner = g.owner.equals(p.getUniqueId());
        if (!owner && !PanelModule.isAdmin(p)) {
            p.sendActionBar(txt("§7Tumba de §f" + g.ownerName));
            return;
        }
        if (e.getAction() == Action.LEFT_CLICK_BLOCK && !p.isSneaking() && !owner) return; // admins: right-click
        loot(g, p);
    }

    /** Nobody breaks it: the owner (and admins) get the items instead. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBreak(BlockBreakEvent e) {
        Grave g = byPos.get(AlarmStore.Pos.of(e.getBlock()));
        if (g == null) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        if (g.owner.equals(p.getUniqueId()) || PanelModule.isAdmin(p)) loot(g, p);
        else p.sendActionBar(txt("§7Tumba de §f" + g.ownerName));
    }

    private void loot(Grave g, Player p) {
        PlayerInventory inv = p.getInventory();
        boolean owner = g.owner.equals(p.getUniqueId());
        List<ItemStack> rest = new ArrayList<>();
        for (Map.Entry<Integer, ItemStack> e : g.items.entrySet()) {
            int slot = e.getKey();
            ItemStack it = e.getValue();
            if (owner && slot >= 0 && slot < inv.getSize()) {
                ItemStack there = inv.getItem(slot);
                if (there == null || there.getType().isAir()) {
                    inv.setItem(slot, it);
                    continue;
                }
            }
            rest.add(it);
        }
        for (ItemStack it : rest) {
            for (ItemStack over : inv.addItem(it).values()) p.getWorld().dropItem(p.getLocation(), over);
        }
        if (g.xp > 0) p.giveExp(g.xp, false);
        g.items.clear();
        g.xp = 0;
        p.playSound(p, Sound.ITEM_ARMOR_EQUIP_GENERIC, 1f, 1f);
        p.sendActionBar(txt(owner ? "§aVocê pegou seus itens de volta." : "§aVocê pegou os itens da tumba de " + g.ownerName + "."));
        if (!owner) plugin.getLogger().info(p.getName() + " abriu a tumba de " + g.ownerName);
        remove(g, false);
    }

    /** Takes the grave away; {@code drop} puts what's left on the ground there. */
    private void remove(Grave g, boolean drop) {
        byId.remove(g.id);
        byPos.remove(g.pos, g);
        ArmorStand a = tags.remove(g.id);
        if (a != null) a.remove();
        World w = Bukkit.getWorld(g.pos.world());
        if (w != null) {
            Block b = w.getBlockAt(g.pos.x(), g.pos.y(), g.pos.z());
            Location at = b.getLocation().add(0.5, 0.5, 0.5);
            if (drop) {
                for (ItemStack it : g.items.values()) w.dropItemNaturally(at, it);
                if (g.xp > 0) w.spawn(at, ExperienceOrb.class, o -> o.setExperience(g.xp));
            }
            if (b.getType() == g.wall) {
                boolean water = b.getBlockData() instanceof Waterlogged wl && wl.isWaterlogged();
                b.setType(water ? Material.WATER : Material.AIR);
            }
        }
        saveLater();
    }

    private void expireDue() {
        long now = System.currentTimeMillis();
        for (Grave g : List.copyOf(byId.values())) {
            if (now < g.expires) continue;
            World w = Bukkit.getWorld(g.pos.world());
            if (w == null) continue;
            // only while the chunk is loaded; otherwise it happens when the chunk loads
            if (!w.isChunkLoaded(g.pos.x() >> 4, g.pos.z() >> 4)) continue;
            remove(g, true);
            Player owner = Bukkit.getPlayer(g.owner);
            if (owner != null) owner.sendMessage(txt("§6[Tumba] §fUma tumba sua sumiu e os itens caíram no chão em §e"
                + g.pos.x() + " " + g.pos.y() + " " + g.pos.z() + "§f."));
        }
    }

    // ------------------------------------------------------------------ protection

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) {
        explode(e.blockList());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        explode(e.blockList());
    }

    /** Explosions don't break it, but each one takes some minutes off. */
    private void explode(List<Block> blocks) {
        if (byPos.isEmpty()) return;
        for (Iterator<Block> it = blocks.iterator(); it.hasNext(); ) {
            Grave g = byPos.get(AlarmStore.Pos.of(it.next()));
            if (g == null) continue;
            it.remove();
            g.expires -= explosionPenalty;
            saveLater();
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent e) {
        if (byPos.isEmpty()) return;
        for (int i = 1; i <= e.getBlocks().size() + 1; i++) {
            if (byPos.containsKey(AlarmStore.Pos.of(e.getBlock().getRelative(e.getDirection(), i)))) {
                e.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent e) {
        if (byPos.isEmpty()) return;
        for (Block b : e.getBlocks()) {
            if (byPos.containsKey(AlarmStore.Pos.of(b))) {
                e.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityChange(EntityChangeBlockEvent e) {
        if (byPos.containsKey(AlarmStore.Pos.of(e.getBlock()))) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ /tumbas

    @Override
    @SuppressWarnings("deprecation")
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("Use dentro do jogo.");
            return true;
        }
        UUID whose = p.getUniqueId();
        String name = p.getName();
        if (args.length >= 1 && PanelModule.isAdmin(p)) {
            OfflinePlayer t = Bukkit.getPlayerExact(args[0]);
            if (t == null) t = Bukkit.getOfflinePlayer(args[0]);
            whose = t.getUniqueId();
            name = t.getName() == null ? args[0] : t.getName();
        }
        Menu m = new Menu(p, whose, name);
        renderList(m);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        if (args.length != 1 || !PanelModule.isAdmin(sender)) return List.of();
        String typed = args[0].toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (Player o : Bukkit.getOnlinePlayers()) if (o.getName().toLowerCase(Locale.ROOT).startsWith(typed)) out.add(o.getName());
        return out;
    }

    private final class Menu implements InventoryHolder {
        final Player player;
        final UUID owner;
        final String ownerName;
        Inventory inventory;
        final Map<Integer, Runnable> actions = new HashMap<>();
        boolean armed;

        Menu(Player player, UUID owner, String ownerName) {
            this.player = player;
            this.owner = owner;
            this.ownerName = ownerName;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private List<Grave> gravesOf(UUID owner) {
        List<Grave> out = new ArrayList<>();
        for (Grave g : byId.values()) if (g.owner.equals(owner)) out.add(g);
        out.sort(Comparator.comparingLong((Grave g) -> g.created).reversed());
        return out;
    }

    private void renderList(Menu m) {
        m.actions.clear();
        boolean mine = m.owner.equals(m.player.getUniqueId());
        m.inventory = Bukkit.createInventory(m, 27, txt("§8" + (mine ? "Suas tumbas" : "Tumbas de " + m.ownerName)));
        List<Grave> list = gravesOf(m.owner);
        long now = System.currentTimeMillis();
        for (int i = 0; i < list.size() && i < 18; i++) {
            Grave g = list.get(i);
            List<String> lore = new ArrayList<>();
            World w = Bukkit.getWorld(g.pos.world());
            lore.add("§7" + dimension(w));
            lore.add("§7X §f" + g.pos.x() + "  §7Y §f" + g.pos.y() + "  §7Z §f" + g.pos.z());
            lore.add("§7" + g.count() + (g.count() == 1 ? " item" : " itens") + (g.xp > 0 ? " e XP" : ""));
            lore.add("§7Morreu há §f" + minutes(now - g.created));
            lore.add("§7Some em §f" + minutes(Math.max(0, g.expires - now)));
            lore.add("");
            lore.add("§eClique pra abrir");
            put(m, i, icon(g.wall, "§eTumba " + (i + 1), lore), () -> renderGrave(m, g));
        }
        if (list.isEmpty()) {
            m.inventory.setItem(13, icon(Material.BARRIER, "§7Nenhuma tumba", List.of(
                "§7Quando você morre com mais de " + (minItems - 1) + " itens,", "§7eles ficam numa tumba.")));
        }
        put(m, 22, icon(Material.BARRIER, "§cFechar", List.of()), () -> m.player.closeInventory());
        m.player.openInventory(m.inventory);
    }

    private void renderGrave(Menu m, Grave g) {
        m.actions.clear();
        m.armed = false;
        m.inventory = Bukkit.createInventory(m, 27, txt("§8Tumba de " + g.ownerName));
        drawGrave(m, g);
        m.player.openInventory(m.inventory);
    }

    private void drawGrave(Menu m, Grave g) {
        m.actions.clear();
        for (int i = 0; i < 27; i++) m.inventory.setItem(i, null);
        long now = System.currentTimeMillis();
        put(m, 4, icon(g.wall, "§eTumba de " + g.ownerName, List.of(
            "§7X §f" + g.pos.x() + "  §7Y §f" + g.pos.y() + "  §7Z §f" + g.pos.z(),
            "§7" + g.count() + (g.count() == 1 ? " item" : " itens"),
            "§7Some em §f" + minutes(Math.max(0, g.expires - now)))), null);
        put(m, 11, icon(Material.COMPASS, "§eLocalizar", List.of("§7Mostra onde ela está.", "§7Precisa estar na mesma dimensão.")),
            () -> {
                if (!byId.containsKey(g.id)) return;
                World w = Bukkit.getWorld(g.pos.world());
                if (w == null || !w.equals(m.player.getWorld())) {
                    m.player.sendMessage(txt("§c[Tumba] Ela está em outra dimensão (" + dimension(w) + ")."));
                    return;
                }
                m.player.closeInventory();
                Block b = w.getBlockAt(g.pos.x(), g.pos.y(), g.pos.z());
                locator.start(m.player, b, "§eTumba de " + g.ownerName, Color.ORANGE, () -> byId.containsKey(g.id));
            });
        put(m, 15, m.armed
                ? icon(Material.RED_CONCRETE, "§c§lClique de novo pra excluir", List.of("§7Os itens caem no chão onde ela está."))
                : icon(Material.LAVA_BUCKET, "§cExcluir tumba", List.of("§7Os itens caem no chão onde ela está.", "§7Precisa de 2 cliques.")),
            () -> {
                if (!byId.containsKey(g.id)) return;
                if (!m.armed) {
                    m.armed = true;
                    drawGrave(m, g);
                    return;
                }
                remove(g, true);
                m.player.sendMessage(txt("§6[Tumba] §fTumba excluída. Os itens caíram em §e" + g.pos.x() + " " + g.pos.y() + " " + g.pos.z() + "§f."));
                renderList(m);
            });
        put(m, 18, icon(Material.ARROW, "§fVoltar", List.of()), () -> renderList(m));
        put(m, 26, icon(Material.BARRIER, "§cFechar", List.of()), () -> m.player.closeInventory());
    }

    private void put(Menu m, int slot, ItemStack it, Runnable action) {
        m.inventory.setItem(slot, it);
        if (action != null) m.actions.put(slot, action);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onMenuClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Menu m)) return;
        e.setCancelled(true);
        if (e.getWhoClicked() != m.player) return;
        int raw = e.getRawSlot();
        if (raw < 0 || raw >= e.getView().getTopInventory().getSize()) return;
        Runnable act = m.actions.get(raw);
        if (act == null) return;
        m.player.playSound(m.player, Sound.UI_BUTTON_CLICK, 0.4f, 1.0f);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (m.player.isOnline() && m.player.getOpenInventory().getTopInventory().getHolder() == m) act.run();
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onMenuClickLast(InventoryClickEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Menu) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onMenuDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Menu) e.setCancelled(true);
    }

    private void closeMenus() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof Menu) p.closeInventory();
        }
    }

    private static ItemStack icon(Material mat, String name, List<String> lore) {
        ItemStack it = new ItemStack(mat);
        ItemMeta meta = it.getItemMeta();
        meta.customName(txt(name));
        meta.lore(lore.stream().map(GravesModule::txt).toList());
        meta.addItemFlags(ItemFlag.values());
        it.setItemMeta(meta);
        return it;
    }

    private static String minutes(long millis) {
        long min = millis / 60_000;
        return min < 1 ? "menos de 1 min" : min + " min";
    }

    private static String dimension(World w) {
        if (w == null) return "Mundo que não existe mais";
        return switch (w.getEnvironment()) {
            case NETHER -> "Nether";
            case THE_END -> "Fim";
            case NORMAL -> "Mundo normal";
            default -> w.getName();
        };
    }

    // ------------------------------------------------------------------ file

    private void saveLater() {
        if (saveTask != null) return;
        saveTask = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            saveTask = null;
            String text = serialize();
            Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> write(text));
        }, 40L);
    }

    private void flush() {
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
            Path tmp = target.resolveSibling("tumbas.yml.tmp");
            Files.writeString(tmp, text, StandardCharsets.UTF_8);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            plugin.getLogger().warning("Não deu pra salvar tumbas.yml: " + e.getMessage());
        }
    }

    private String serialize() {
        YamlConfiguration y = new YamlConfiguration();
        for (Grave g : byId.values()) {
            String p = "tumbas." + g.id + ".";
            y.set(p + "dono", g.owner.toString());
            y.set(p + "nome-do-dono", g.ownerName);
            y.set(p + "mundo", g.pos.world().toString());
            y.set(p + "x", g.pos.x());
            y.set(p + "y", g.pos.y());
            y.set(p + "z", g.pos.z());
            y.set(p + "parede", g.wall.name());
            y.set(p + "criada", g.created);
            y.set(p + "some-em", g.expires);
            y.set(p + "xp", g.xp);
            for (Map.Entry<Integer, ItemStack> e : g.items.entrySet()) {
                y.set(p + "itens." + e.getKey(), Base64.getEncoder().encodeToString(e.getValue().serializeAsBytes()));
            }
        }
        return y.saveToString();
    }

    private void load() {
        if (!file.isFile()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection all = y.getConfigurationSection("tumbas");
        if (all == null) return;
        for (String k : all.getKeys(false)) {
            ConfigurationSection s = all.getConfigurationSection(k);
            try {
                Grave g = new Grave(UUID.fromString(k));
                g.owner = UUID.fromString(s.getString("dono"));
                g.ownerName = s.getString("nome-do-dono", "?");
                g.pos = new AlarmStore.Pos(UUID.fromString(s.getString("mundo")), s.getInt("x"), s.getInt("y"), s.getInt("z"));
                Material wall = Material.matchMaterial(s.getString("parede", "COBBLESTONE_WALL"));
                g.wall = wall == null ? Material.COBBLESTONE_WALL : wall;
                g.created = s.getLong("criada");
                g.expires = s.getLong("some-em");
                g.xp = s.getInt("xp");
                ConfigurationSection items = s.getConfigurationSection("itens");
                if (items != null) for (String slot : items.getKeys(false)) {
                    g.items.put(Integer.parseInt(slot), ItemStack.deserializeBytes(Base64.getDecoder().decode(items.getString(slot))));
                }
                byId.put(g.id, g);
                byPos.put(g.pos, g);
            } catch (RuntimeException e) {
                plugin.getLogger().warning("Tumba com erro em tumbas.yml (" + k + "): " + e.getMessage());
            }
        }
    }

    private static Component txt(String legacy) {
        return LegacyComponentSerializer.legacySection().deserialize(legacy).decoration(TextDecoration.ITALIC, false);
    }
}
