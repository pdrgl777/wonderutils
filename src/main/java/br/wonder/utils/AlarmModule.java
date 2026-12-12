package br.wonder.utils;

import io.papermc.paper.event.player.AsyncChatEvent;
import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.TileState;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Vehicle;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockReceiveGameEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Team;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

/**
 * Alarm sensor: a third tier of the sculk sensor (calibrated sensor + echo shards + redstone).
 * Placed, it silently logs every player who makes a vibration near it: no redstone, no sound, no
 * message to anyone. The owner (and whoever they gave access to) only finds out by going there and
 * reading its log book. If someone else breaks it, the owner is warned.
 *
 * Players are always kept by UUID. The vibration event fires a lot, so the first thing it does is
 * a map lookup by block position, and nothing touches the disk on the main thread.
 */
final class AlarmModule implements Listener, TabExecutor {

    static final String PERM_USE = "wonderutils.alarm.use";
    static final String PERM_ADMIN = "wonderutils.alarm.admin";
    static final String PERM_BYPASS = "wonderutils.alarm.bypass";
    private static final String DEFAULT_NAME = "Alarme";
    private static final int MAX_PENDING = 50;
    private static final long LOCATE_MILLIS = 120_000;

    /** What each vibration means in the book. Null: not logged (the closing half of an action). */
    private static final Map<String, String> ACTIONS = new HashMap<>();

    static {
        String[][] pairs = {
            {"step", "andou"}, {"swim", "nadou"}, {"splash", "nadou"}, {"hit_ground", "pulou"},
            {"elytra_glide", "voou de elytra"}, {"flap", "voou"},
            {"block_open", "abriu porta ou portão"}, {"block_close", null},
            {"container_open", "mexeu num baú"}, {"container_close", null},
            {"block_place", "colocou bloco"}, {"block_destroy", "quebrou bloco"},
            {"block_change", "mexeu num bloco"},
            {"block_activate", "usou botão ou alavanca"}, {"block_deactivate", null},
            {"projectile_shoot", "atirou"}, {"projectile_land", null},
            {"prime_fuse", "acendeu TNT"},
            {"fluid_pickup", "mexeu com água ou lava"}, {"fluid_place", "mexeu com água ou lava"},
            {"eat", "comeu ou bebeu"}, {"drink", "comeu ou bebeu"},
            {"equip", "trocou de armadura"}, {"unequip", "trocou de armadura"},
            {"entity_interact", "mexeu num mob"}, {"entity_mount", "mexeu num mob"},
            {"entity_dismount", null}, {"entity_damage", "atacou algo"}, {"entity_die", "morreu"},
            {"entity_place", "colocou algo"}, {"shear", "tosquiou"},
            {"teleport", "usou pérola do Fim"}, {"note_block_play", "tocou bloco musical"},
            {"instrument_play", "tocou corneta"}, {"item_interact_start", null},
            {"item_interact_finish", "usou item"},
            {"sculk_sensor_tendrils_clicking", null}, {"shriek", null},
        };
        for (String[] p : pairs) ACTIONS.put(p[0], p[1]);
    }

    private final Plugin plugin;
    private final AlarmStore store;
    private final NamespacedKey recipeKey, itemKey, idKey;
    private final Map<UUID, Placing> placing = new HashMap<>();
    private final Map<UUID, Track> tracks = new ConcurrentHashMap<>();
    private BukkitTask trackTask;

    private boolean enabled = true;
    private boolean recipeOn = true;
    private int limit = 5;
    private long visitGap = 30_000;
    private int maxVisits = 100;
    private int locateRadius = 80;
    private ZoneId zone = ZoneId.of("America/Sao_Paulo");
    private boolean checkedLoaded;

    AlarmModule(Plugin plugin) {
        this.plugin = plugin;
        this.store = new AlarmStore(plugin);
        this.recipeKey = new NamespacedKey(plugin, "sensor_de_alarme");
        this.itemKey = new NamespacedKey(plugin, "alarme");
        this.idKey = new NamespacedKey(plugin, "alarme_id");
    }

    void configure(boolean enabled, boolean recipe, int limit, int gapSeconds, int maxVisits, int radius, String zone) {
        boolean recipeChanged = this.recipeOn != (enabled && recipe) || Bukkit.getRecipe(recipeKey) == null;
        this.enabled = enabled;
        this.recipeOn = enabled && recipe;
        this.limit = limit;
        this.visitGap = gapSeconds * 1000L;
        this.maxVisits = maxVisits;
        this.locateRadius = radius;
        try {
            this.zone = ZoneId.of(zone == null || zone.isBlank() ? "America/Sao_Paulo" : zone.trim());
        } catch (Exception e) {
            plugin.getLogger().warning("sensor-de-alarme.fuso-horario inválido (" + zone + "), usando America/Sao_Paulo");
            this.zone = ZoneId.of("America/Sao_Paulo");
        }
        if (recipeChanged) updateRecipe();
        if (!enabled) {
            closeMenus();
            for (UUID id : List.copyOf(tracks.keySet())) stopTrack(id, null);
        }
        if (!checkedLoaded) {
            checkedLoaded = true;
            // alarms in chunks that were already loaded when the plugin started
            Bukkit.getScheduler().runTask(plugin, () -> {
                for (World w : Bukkit.getWorlds()) for (Chunk c : w.getLoadedChunks()) check(c);
            });
        }
    }

    void stop() {
        for (UUID id : List.copyOf(tracks.keySet())) stopTrack(id, null);
        if (trackTask != null) trackTask.cancel();
        trackTask = null;
        closeMenus();
        Bukkit.removeRecipe(recipeKey, false);
        store.flush();
    }

    // ------------------------------------------------------------------ item and recipe

    private void updateRecipe() {
        Bukkit.removeRecipe(recipeKey, false);
        if (recipeOn) {
            ShapedRecipe r = new ShapedRecipe(recipeKey, alarmItem(null, null));
            r.shape("RER", "ECE", "RER");
            r.setIngredient('R', Material.REDSTONE);
            r.setIngredient('E', Material.ECHO_SHARD);
            r.setIngredient('C', Material.CALIBRATED_SCULK_SENSOR);
            Bukkit.addRecipe(r, true);
            for (Player p : Bukkit.getOnlinePlayers()) p.discoverRecipe(recipeKey);
        } else {
            Bukkit.updateRecipes();
        }
    }

    /** An alarm can't be used as the calibrated sensor of another alarm. */
    @EventHandler
    public void onPrepareCraft(PrepareItemCraftEvent e) {
        Recipe r = e.getRecipe();
        if (!(r instanceof ShapedRecipe sr) || !sr.getKey().equals(recipeKey)) return;
        for (ItemStack it : e.getInventory().getMatrix()) {
            if (isAlarmItem(it)) {
                e.getInventory().setResult(null);
                return;
            }
        }
    }

    ItemStack alarmItem(String name, UUID id) {
        ItemStack it = new ItemStack(Material.CALIBRATED_SCULK_SENSOR);
        ItemMeta meta = it.getItemMeta();
        meta.itemName(txt("§5Sensor de Alarme"));
        if (name != null) meta.customName(Component.text(name));
        meta.lore(List.of(
            txt("§dSensor de alarme"),
            txt("§7Renomeie na bigorna e coloque."),
            txt("§7Agache e clique nele com a mão"),
            txt("§7vazia pra ler o registro.")));
        meta.setEnchantmentGlintOverride(true);
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.set(itemKey, PersistentDataType.BYTE, (byte) 1);
        if (id != null) pdc.set(idKey, PersistentDataType.STRING, id.toString());
        it.setItemMeta(meta);
        return it;
    }

    boolean isAlarmItem(ItemStack it) {
        return it != null && it.getType() == Material.CALIBRATED_SCULK_SENSOR && it.hasItemMeta()
            && it.getItemMeta().getPersistentDataContainer().has(itemKey);
    }

    private static String nameOf(ItemStack it) {
        ItemMeta meta = it.getItemMeta();
        if (meta == null || !meta.hasCustomName()) return null;
        String s = PlainTextComponentSerializer.plainText().serialize(meta.customName())
            .replaceAll("§.", "").trim();
        if (s.isEmpty()) return null;
        return s.length() > 32 ? s.substring(0, 32) : s;
    }

    // ------------------------------------------------------------------ placing

    /** Decided in the HIGH handler, applied in MONITOR (only if nobody cancelled the placing). */
    private record Placing(Block block, AlarmStore.Alarm existing, UUID owner, String ownerName, String name) {}

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlaceCheck(BlockPlaceEvent e) {
        Player p = e.getPlayer();
        placing.remove(p.getUniqueId());
        ItemStack it = e.getItemInHand();
        if (!isAlarmItem(it)) return;
        if (!enabled) {
            e.setCancelled(true);
            p.sendActionBar(txt("§cOs alarmes estão desligados no servidor."));
            return;
        }
        if (!p.hasPermission(PERM_USE)) {
            e.setCancelled(true);
            p.sendActionBar(txt("§cVocê não pode usar alarmes."));
            return;
        }
        Block b = e.getBlockPlaced();
        String id = it.getItemMeta().getPersistentDataContainer().get(idKey, PersistentDataType.STRING);
        AlarmStore.Alarm existing = id == null ? null : store.get(parse(id));
        if (existing != null && existing.placed) existing = null; // a copy of one that is already placed
        UUID owner = p.getUniqueId();
        String ownerName = p.getName();
        if (existing != null && !existing.owner.equals(owner)) {
            // someone with access took it: it only stays the old owner's if it goes back where it was
            if (nearOrigin(existing, b)) {
                owner = existing.owner;
                ownerName = existing.ownerName;
            } else {
                existing = null;
            }
        }
        int max = limitFor(owner);
        int used = 0;
        for (AlarmStore.Alarm a : store.ownedBy(owner)) {
            if (a.placed && (existing == null || a != existing)) used++;
        }
        if (used >= max) {
            e.setCancelled(true);
            p.sendMessage(txt(owner.equals(p.getUniqueId())
                ? "§c[Alarme] Você já tem " + used + " alarmes, o limite é " + max + "."
                : "§c[Alarme] " + ownerName + " já está no limite de alarmes (" + max + ")."));
            return;
        }
        String base = nameOf(it);
        if (base == null) base = DEFAULT_NAME;
        String name = existing != null && base.equals(existing.name) ? base : freeName(owner, base, existing);
        placing.put(p.getUniqueId(), new Placing(b, existing, owner, ownerName, name));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        Player p = e.getPlayer();
        Placing pl = placing.remove(p.getUniqueId());
        if (pl == null || !pl.block().equals(e.getBlockPlaced())) return;
        AlarmStore.Alarm a = pl.existing();
        if (a == null) {
            // an item that came from another alarm and went somewhere else: that one is over
            String oldId = e.getItemInHand().getItemMeta().getPersistentDataContainer().get(idKey, PersistentDataType.STRING);
            AlarmStore.Alarm old = oldId == null ? null : store.get(parse(oldId));
            if (old != null && !old.placed) store.delete(old);
            a = store.create(pl.owner(), pl.ownerName(), pl.name());
        } else {
            a.name = pl.name();
        }
        store.place(a, pl.block());
        AlarmStore.Alarm placed = a;
        Bukkit.getScheduler().runTask(plugin, () -> mark(placed, pl.block()));
        String msg = "§a[Alarme] Alarme §f\"" + a.name + "\" §aarmado.";
        if (!a.owner.equals(p.getUniqueId())) msg = "§a[Alarme] Alarme §f\"" + a.name + "\" §avoltou pro lugar (de " + a.ownerName + ").";
        p.sendMessage(txt(msg));
        p.playSound(p, Sound.BLOCK_SCULK_SENSOR_PLACE, 0.6f, 1.4f);
    }

    /** Writes the alarm into the block too (owner and name), once the block really exists. */
    private void mark(AlarmStore.Alarm a, Block b) {
        if (store.get(a.id) != a || !a.placed) return;
        if (b.getType() != Material.CALIBRATED_SCULK_SENSOR) {
            store.delete(a);
            return;
        }
        BlockState st = b.getState();
        if (!(st instanceof TileState ts)) return;
        PersistentDataContainer pdc = ts.getPersistentDataContainer();
        pdc.set(idKey, PersistentDataType.STRING, a.id.toString());
        pdc.set(new NamespacedKey(plugin, "alarme_dono"), PersistentDataType.STRING, a.owner.toString());
        pdc.set(new NamespacedKey(plugin, "alarme_nome"), PersistentDataType.STRING, a.name);
        ts.update(true, false);
    }

    private static boolean nearOrigin(AlarmStore.Alarm a, Block b) {
        if (a.pos == null || !a.pos.world().equals(b.getWorld().getUID())) return false;
        return Math.abs(a.pos.x() - b.getX()) <= 1 && Math.abs(a.pos.y() - b.getY()) <= 1
            && Math.abs(a.pos.z() - b.getZ()) <= 1;
    }

    /** "Portão", then "Portão (1)", "Portão (2)"... among the owner's alarms. */
    private String freeName(UUID owner, String base, AlarmStore.Alarm self) {
        Set<String> taken = new java.util.HashSet<>();
        for (AlarmStore.Alarm a : store.ownedBy(owner)) {
            if (a != self && a.placed) taken.add(a.name.toLowerCase(Locale.ROOT));
        }
        if (!taken.contains(base.toLowerCase(Locale.ROOT))) return base;
        for (int i = 1; ; i++) {
            String n = base + " (" + i + ")";
            if (!taken.contains(n.toLowerCase(Locale.ROOT))) return n;
        }
    }

    private int limitFor(UUID player) {
        Integer own = store.limitOf(player);
        return own != null ? own : limit;
    }

    // ------------------------------------------------------------------ vibrations

    private record Who(UUID id, String name) {}

    @EventHandler(priority = EventPriority.LOWEST)
    public void onVibration(BlockReceiveGameEvent e) {
        AlarmStore.Alarm a = store.at(e.getBlock());
        if (a == null) return;
        // never activates: no redstone, no sound, the intruder sees nothing
        e.setCancelled(true);
        if (!enabled) return;
        String action = ACTIONS.getOrDefault(e.getEvent().getKey().getKey(), "fez barulho");
        if (action == null) return;
        Who who = responsible(e.getEntity());
        if (who == null || who.id().equals(a.owner)) return;
        Player online = Bukkit.getPlayer(who.id());
        if (online != null && online.hasPermission(PERM_BYPASS)) return;
        log(a, who, action);
    }

    /** Again at the end, in case another plugin un-cancelled it. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onVibrationLast(BlockReceiveGameEvent e) {
        if (store.at(e.getBlock()) != null) e.setCancelled(true);
    }

    private static Who responsible(Entity e) {
        if (e == null) return null;
        if (e instanceof Player p) return new Who(p.getUniqueId(), p.getName());
        if (e instanceof Projectile pr && pr.getShooter() instanceof Player p) return new Who(p.getUniqueId(), p.getName());
        if (e instanceof TNTPrimed t && t.getSource() instanceof Player p) return new Who(p.getUniqueId(), p.getName());
        if (e instanceof Item it && it.getThrower() != null) {
            UUID t = it.getThrower();
            OfflinePlayer op = Bukkit.getOfflinePlayer(t);
            return new Who(t, op.getName() == null ? "?" : op.getName());
        }
        if (e instanceof Vehicle v) {
            for (Entity rider : v.getPassengers()) {
                if (rider instanceof Player p) return new Who(p.getUniqueId(), p.getName());
            }
        }
        return null;
    }

    private void log(AlarmStore.Alarm a, Who who, String action) {
        long now = System.currentTimeMillis();
        AlarmStore.Visit visit = null;
        for (int i = 0; i < a.visits.size() && i < 20; i++) {
            AlarmStore.Visit v = a.visits.get(i);
            if (v.player.equals(who.id()) && now - v.end <= visitGap) {
                visit = v;
                break;
            }
        }
        if (visit == null) {
            visit = new AlarmStore.Visit();
            visit.player = who.id();
            visit.name = who.name();
            visit.trusted = hasAccess(a, who.id(), who.name());
            visit.start = now;
            a.visits.add(0, visit);
            while (a.visits.size() > maxVisits) a.visits.remove(a.visits.size() - 1);
        }
        visit.end = now;
        visit.actions.merge(action, 1, Integer::sum);
        store.saveLater();
    }

    // ------------------------------------------------------------------ who can see what

    static boolean isAdmin(CommandSender s) {
        return PanelModule.isAdmin(s) || s.hasPermission(PERM_ADMIN);
    }

    /** Access given by the owner, one by one or to their whole team. Doesn't count the owner. */
    private static boolean hasAccess(AlarmStore.Alarm a, UUID id, String name) {
        if (a.access.contains(id)) return true;
        return a.team && sameTeam(a.ownerName, name);
    }

    private static boolean sameTeam(String a, String b) {
        if (a == null || b == null) return false;
        Team t = Bukkit.getScoreboardManager().getMainScoreboard().getEntryTeam(a);
        return t != null && t.hasEntry(b);
    }

    private static String teamOf(String name) {
        Team t = name == null ? null : Bukkit.getScoreboardManager().getMainScoreboard().getEntryTeam(name);
        return t == null ? null : t.getName();
    }

    private static boolean canSee(Player p, AlarmStore.Alarm a) {
        return a.owner.equals(p.getUniqueId()) || isAdmin(p) || hasAccess(a, p.getUniqueId(), p.getName());
    }

    private static boolean canManage(Player p, UUID owner) {
        return owner.equals(p.getUniqueId()) || isAdmin(p);
    }

    // ------------------------------------------------------------------ reading the book

    @EventHandler(priority = EventPriority.LOW)
    public void onRead(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        Player p = e.getPlayer();
        if (!p.isSneaking() || !p.getInventory().getItemInMainHand().isEmpty()) return;
        AlarmStore.Alarm a = store.at(e.getClickedBlock());
        if (a == null || !enabled || !canSee(p, a)) return; // others: nothing happens, like any sensor
        if (e.getClickedBlock().getType() != Material.CALIBRATED_SCULK_SENSOR) {
            store.delete(a);
            return;
        }
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) return;
        p.openBook(AlarmBook.build(a, zone));
    }

    // ------------------------------------------------------------------ breaking

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        AlarmStore.Alarm a = store.at(e.getBlock());
        if (a == null) return;
        Player p = e.getPlayer();
        e.setDropItems(false);
        e.setExpToDrop(0);
        boolean owner = a.owner.equals(p.getUniqueId());
        boolean pickaxe = Tag.ITEMS_PICKAXES.isTagged(p.getInventory().getItemInMainHand().getType());
        boolean keeps = pickaxe && (owner || isAdmin(p) || hasAccess(a, p.getUniqueId(), p.getName()));
        if (!owner) warnBroken(a, "foi §lQUEBRADO§c por §f" + p.getName(), "por " + p.getName());
        if (keeps) {
            store.unplace(a);
            Location at = e.getBlock().getLocation().add(0.5, 0.3, 0.5);
            e.getBlock().getWorld().dropItemNaturally(at, alarmItem(a.name, a.id));
        } else {
            store.delete(a);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) {
        explode(e.blockList());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        explode(e.blockList());
    }

    /** Blown up: gone for good, no drop. */
    private void explode(List<Block> blocks) {
        if (store.isEmpty()) return;
        for (Iterator<Block> it = blocks.iterator(); it.hasNext(); ) {
            Block b = it.next();
            AlarmStore.Alarm a = store.at(b);
            if (a == null) continue;
            it.remove();
            b.setType(Material.AIR, false);
            warnBroken(a, "foi destruído (explosão)", "explosão");
            store.delete(a);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent e) {
        if (store.isEmpty()) return;
        Block b = e.getBlock();
        for (int i = 1; i <= e.getBlocks().size() + 1; i++) {
            if (store.at(b.getRelative(e.getDirection(), i)) != null) {
                e.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent e) {
        if (store.isEmpty()) return;
        for (Block b : e.getBlocks()) {
            if (store.at(b) != null) {
                e.setCancelled(true);
                return;
            }
        }
    }

    /** Withers, endermen and the like can't take it. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityChange(EntityChangeBlockEvent e) {
        if (store.at(e.getBlock()) != null) e.setCancelled(true);
    }

    /** WorldEdit, /setblock...: when the chunk loads, forget alarms whose block isn't there anymore. */
    @EventHandler
    public void onChunkLoad(ChunkLoadEvent e) {
        check(e.getChunk());
    }

    private void check(Chunk c) {
        if (store.isEmpty()) return;
        UUID world = c.getWorld().getUID();
        for (AlarmStore.Alarm a : store.all()) {
            if (!a.placed || a.pos == null || !a.pos.world().equals(world)) continue;
            if (a.pos.x() >> 4 != c.getX() || a.pos.z() >> 4 != c.getZ()) continue;
            Block b = c.getWorld().getBlockAt(a.pos.x(), a.pos.y(), a.pos.z());
            boolean ok = b.getType() == Material.CALIBRATED_SCULK_SENSOR;
            if (ok && b.getState() instanceof TileState ts) {
                String id = ts.getPersistentDataContainer().get(idKey, PersistentDataType.STRING);
                ok = id == null || id.equals(a.id.toString());
            }
            if (!ok) store.delete(a);
        }
    }

    private void warnBroken(AlarmStore.Alarm a, String chat, String shortReason) {
        Player owner = Bukkit.getPlayer(a.owner);
        if (owner != null) {
            owner.sendMessage(txt("§c[Alarme] §f[" + a.name + "] §c" + chat + "§c!"));
            owner.showTitle(Title.title(txt("§c§l!! Alarme quebrado"), txt("§f[" + a.name + "] §7" + shortReason),
                Title.Times.times(Duration.ofMillis(250), Duration.ofSeconds(3), Duration.ofMillis(750))));
            owner.playSound(owner, Sound.BLOCK_BELL_USE, 1.0f, 1.0f);
        } else {
            String when = AlarmBook.day(System.currentTimeMillis(), zone, true) + " " + AlarmBook.time(System.currentTimeMillis(), zone);
            store.addPending(a.owner, "§f[" + a.name + "] §c" + chat + " §7(" + when + ")", MAX_PENDING);
        }
    }

    // ------------------------------------------------------------------ join and quit

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (recipeOn) p.discoverRecipe(recipeKey);
        boolean renamed = false;
        for (AlarmStore.Alarm a : store.all()) {
            if (a.owner.equals(p.getUniqueId()) && !p.getName().equals(a.ownerName)) {
                a.ownerName = p.getName();
                renamed = true;
            }
            if (a.access.contains(p.getUniqueId()) && !p.getName().equals(a.accessNames.get(p.getUniqueId()))) {
                a.accessNames.put(p.getUniqueId(), p.getName());
                renamed = true;
            }
        }
        if (renamed) store.saveLater();
        List<String> pending = store.takePending(p.getUniqueId());
        if (pending.isEmpty()) return;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline()) return;
            p.sendMessage(txt("§c[Alarme] Enquanto você estava fora:"));
            for (String line : pending) p.sendMessage(txt(" " + line));
            p.showTitle(Title.title(txt("§c§l!! Alarme quebrado"),
                txt("§7" + (pending.size() == 1 ? "1 aviso no chat" : pending.size() + " avisos no chat")),
                Title.Times.times(Duration.ofMillis(250), Duration.ofSeconds(3), Duration.ofMillis(750))));
            p.playSound(p, Sound.BLOCK_BELL_USE, 1.0f, 1.0f);
        }, 40L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        placing.remove(e.getPlayer().getUniqueId());
        stopTrack(e.getPlayer().getUniqueId(), null);
    }

    // ------------------------------------------------------------------ /alarmes

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length >= 1 && (args[0].equalsIgnoreCase("limite") || args[0].equalsIgnoreCase("limit"))) {
            limitCommand(sender, label, args);
            return true;
        }
        if (!(sender instanceof Player p)) {
            sender.sendMessage("Use dentro do jogo. No console: /" + label + " limite <jogador> <número|padrão>");
            return true;
        }
        if (!enabled) {
            p.sendMessage(txt("§c[Alarme] Os alarmes estão desligados no servidor."));
            return true;
        }
        if (!p.hasPermission(PERM_USE)) {
            p.sendMessage(txt("§c[Alarme] Você não pode usar alarmes."));
            return true;
        }
        Menu m = new Menu(p);
        m.mode = Mode.PEOPLE;
        render(m);
        return true;
    }

    /** /alarmes limite <jogador> [número|padrão], OPs and pedrogl777 only. */
    @SuppressWarnings("deprecation")
    private void limitCommand(CommandSender sender, String label, String[] args) {
        if (!PanelModule.isAdmin(sender)) {
            sender.sendMessage(txt("§c[Alarme] Você não tem permissão pra isso."));
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(txt("§e[Alarme] Use /" + label + " limite <jogador> <número|padrão>. Padrão do servidor: " + limit));
            return;
        }
        OfflinePlayer target = Bukkit.getPlayerExact(args[1]);
        if (target == null) target = Bukkit.getOfflinePlayerIfCached(args[1]);
        if (target == null) target = Bukkit.getOfflinePlayer(args[1]);
        if (!target.hasPlayedBefore() && !target.isOnline()) {
            sender.sendMessage(txt("§c[Alarme] Esse jogador nunca entrou no servidor."));
            return;
        }
        String name = target.getName() == null ? args[1] : target.getName();
        if (args.length < 3) {
            Integer own = store.limitOf(target.getUniqueId());
            sender.sendMessage(txt("§e[Alarme] Limite de " + name + ": §f" + limitFor(target.getUniqueId())
                + (own == null ? " §7(padrão do servidor)" : " §7(próprio)")));
            return;
        }
        String v = args[2].toLowerCase(Locale.ROOT);
        if (v.equals("padrão") || v.equals("padrao") || v.equals("default")) {
            store.setLimit(target.getUniqueId(), null);
            sender.sendMessage(txt("§a[Alarme] " + name + " voltou pro limite padrão (" + limit + ")."));
            plugin.getLogger().info(sender.getName() + " voltou o limite de alarmes de " + name + " pro padrão");
            return;
        }
        int n;
        try {
            n = Integer.parseInt(v);
        } catch (NumberFormatException ex) {
            sender.sendMessage(txt("§c[Alarme] Isso não é um número: " + args[2]));
            return;
        }
        n = Math.max(0, Math.min(1000, n));
        store.setLimit(target.getUniqueId(), n);
        sender.sendMessage(txt("§a[Alarme] Limite de " + name + ": §f" + n + " alarmes."));
        plugin.getLogger().info(sender.getName() + " mudou o limite de alarmes de " + name + " para " + n);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        if (!PanelModule.isAdmin(sender)) return List.of();
        String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
        List<String> options = switch (args.length) {
            case 1 -> List.of("limite");
            case 2 -> Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
            case 3 -> List.of("padrão", "5", "10");
            default -> List.<String>of();
        };
        if (args.length >= 2 && !args[0].equalsIgnoreCase("limite")) return List.of();
        List<String> out = new ArrayList<>();
        for (String s : options) if (s.toLowerCase(Locale.ROOT).startsWith(typed)) out.add(s);
        return out;
    }

    // ------------------------------------------------------------------ menus

    private enum Mode { PEOPLE, ALARMS, ALARM, ACCESS, ADD }

    private final class Menu implements InventoryHolder {
        final Player player;
        Mode mode = Mode.PEOPLE;
        UUID owner;
        /** The alarm open in ALARM, or the only target of ACCESS/ADD (null there = all of the owner's). */
        UUID alarm;
        int page;
        Inventory inventory;
        final Map<Integer, Runnable> actions = new HashMap<>();

        Menu(Player player) {
            this.player = player;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private void render(Menu m) {
        m.actions.clear();
        switch (m.mode) {
            case PEOPLE -> renderPeople(m);
            case ALARMS -> renderAlarms(m);
            case ALARM -> renderAlarm(m);
            case ACCESS -> renderAccess(m);
            case ADD -> renderAdd(m);
        }
    }

    private void go(Menu m, Mode mode) {
        m.mode = mode;
        m.page = 0;
        render(m);
    }

    /** Page 1: whose alarms you can see. Your own head first. */
    private void renderPeople(Menu m) {
        Player p = m.player;
        Map<UUID, String> names = new LinkedHashMap<>();
        Map<UUID, Integer> count = new HashMap<>();
        names.put(p.getUniqueId(), p.getName());
        count.put(p.getUniqueId(), 0);
        List<AlarmStore.Alarm> visible = new ArrayList<>();
        for (AlarmStore.Alarm a : store.all()) if (a.placed && canSee(p, a)) visible.add(a);
        visible.sort(Comparator.comparing(a -> a.ownerName.toLowerCase(Locale.ROOT)));
        for (AlarmStore.Alarm a : visible) {
            names.putIfAbsent(a.owner, a.ownerName);
            count.merge(a.owner, 1, Integer::sum);
        }
        List<UUID> owners = new ArrayList<>(names.keySet());
        List<UUID> shown = page(owners, m.page);
        Inventory inv = create(m, "Alarmes" + pages(owners.size(), m.page));
        for (int i = 0; i < shown.size(); i++) {
            UUID o = shown.get(i);
            int n = count.getOrDefault(o, 0);
            boolean me = o.equals(p.getUniqueId());
            List<String> lore = new ArrayList<>();
            lore.add("§7" + (n == 1 ? "1 alarme" : n + " alarmes"));
            lore.add("");
            lore.add("§eClique pra ver");
            put(m, i, head(o, "§e" + names.get(o) + (me ? " §7(você)" : ""), lore), () -> {
                m.owner = o;
                go(m, Mode.ALARMS);
            });
        }
        bottom(m, owners.size());
        put(m, 48, icon(Material.PLAYER_HEAD, "§eAcessos dos meus alarmes", List.of(
            "§7Quem pode ver todos os seus alarmes.", "§7Também dá pra liberar pro seu time.")), () -> {
            m.owner = p.getUniqueId();
            m.alarm = null;
            go(m, Mode.ACCESS);
        });
        p.openInventory(inv);
    }

    /** One person's alarms: name, dimension and coordinates. Never who came by. */
    private void renderAlarms(Menu m) {
        Player p = m.player;
        List<AlarmStore.Alarm> list = new ArrayList<>();
        for (AlarmStore.Alarm a : store.ownedBy(m.owner)) if (a.placed && canSee(p, a)) list.add(a);
        list.sort(Comparator.comparing(a -> a.name.toLowerCase(Locale.ROOT)));
        String ownerName = m.owner.equals(p.getUniqueId()) ? "Seus alarmes" : "Alarmes de " + nameOf(m.owner);
        Inventory inv = create(m, ownerName + pages(list.size(), m.page));
        List<AlarmStore.Alarm> shown = page(list, m.page);
        for (int i = 0; i < shown.size(); i++) {
            AlarmStore.Alarm a = shown.get(i);
            List<String> lore = new ArrayList<>(where(p, a));
            lore.add("");
            lore.add("§eClique pra abrir");
            put(m, i, icon(Material.CALIBRATED_SCULK_SENSOR, "§e" + a.name, lore), () -> {
                m.alarm = a.id;
                go(m, Mode.ALARM);
            });
        }
        if (list.isEmpty()) {
            inv.setItem(22, icon(Material.BARRIER, "§7Nenhum alarme colocado", List.of(
                "§7Crafte um sensor de alarme:", "§7sensor calibrado no meio, fragmentos", "§7de eco nos lados e redstone nos cantos.")));
        }
        bottom(m, list.size());
        put(m, 47, icon(Material.ARROW, "§fVoltar", List.of()), () -> go(m, Mode.PEOPLE));
        if (canManage(p, m.owner)) {
            put(m, 48, icon(Material.PLAYER_HEAD, "§eAcessos de todos", List.of(
                "§7Quem pode ver todos esses alarmes.")), () -> {
                m.alarm = null;
                go(m, Mode.ACCESS);
            });
        }
        p.openInventory(inv);
    }

    private void renderAlarm(Menu m) {
        Player p = m.player;
        AlarmStore.Alarm a = store.get(m.alarm);
        if (a == null || !a.placed || !canSee(p, a)) {
            p.sendMessage(txt("§c[Alarme] Esse alarme não existe mais."));
            go(m, Mode.ALARMS);
            return;
        }
        Inventory inv = create(m, a.name);
        List<String> info = new ArrayList<>();
        info.add("§7Dono: §f" + a.ownerName);
        info.addAll(where(p, a));
        put(m, 13, icon(Material.CALIBRATED_SCULK_SENSOR, "§e" + a.name, info), null);
        put(m, 11, icon(Material.COMPASS, "§eLocalizar", List.of(
            "§7Mostra onde ele está.", "§7Precisa estar a até " + locateRadius + " blocos.")), () -> locate(p, a));
        if (canManage(p, a.owner)) {
            int n = a.access.size();
            put(m, 15, icon(Material.PLAYER_HEAD, "§eAcessos", List.of(
                "§7" + (n == 1 ? "1 pessoa" : n + " pessoas") + (a.team ? " + seu time" : ""),
                "§7Quem tem acesso vê esse alarme aqui", "§7e lê o registro no local.")), () -> go(m, Mode.ACCESS));
        }
        for (int s = 45; s < 54; s++) inv.setItem(s, filler());
        put(m, 45, icon(Material.ARROW, "§fVoltar", List.of()), () -> go(m, Mode.ALARMS));
        put(m, 49, icon(Material.BARRIER, "§cFechar", List.of()), () -> p.closeInventory());
        p.openInventory(inv);
    }

    private List<AlarmStore.Alarm> targets(Menu m) {
        if (m.alarm != null) {
            AlarmStore.Alarm a = store.get(m.alarm);
            return a == null ? List.of() : List.of(a);
        }
        return store.ownedBy(m.owner);
    }

    private String targetName(Menu m, List<AlarmStore.Alarm> targets) {
        return m.alarm != null && !targets.isEmpty() ? targets.get(0).name : "todos os alarmes";
    }

    /** Who has access; click one to take it away. Plus: add people, and the team switch. */
    private void renderAccess(Menu m) {
        Player p = m.player;
        if (!canManage(p, m.owner)) {
            go(m, Mode.PEOPLE);
            return;
        }
        List<AlarmStore.Alarm> targets = targets(m);
        Map<UUID, String> people = new LinkedHashMap<>();
        boolean team = !targets.isEmpty();
        for (AlarmStore.Alarm a : targets) {
            for (UUID u : a.access) people.putIfAbsent(u, a.accessNames.getOrDefault(u, "?"));
            team &= a.team;
        }
        String what = targetName(m, targets);
        List<UUID> ids = new ArrayList<>(people.keySet());
        Inventory inv = create(m, "Acessos: " + what + pages(ids.size(), m.page));
        List<UUID> shown = page(ids, m.page);
        for (int i = 0; i < shown.size(); i++) {
            UUID u = shown.get(i);
            String name = people.get(u);
            int has = 0;
            for (AlarmStore.Alarm a : targets) if (a.access.contains(u)) has++;
            List<String> lore = new ArrayList<>();
            if (m.alarm == null) lore.add("§7Em " + has + " de " + targets.size() + " alarmes");
            lore.add("§cClique pra tirar o acesso");
            put(m, i, head(u, "§f" + name, lore), () -> {
                for (AlarmStore.Alarm a : targets) {
                    a.access.remove(u);
                    a.accessNames.remove(u);
                }
                store.saveLater();
                p.sendMessage(txt("§e[Alarme] " + name + " não tem mais acesso a " + what + "."));
                render(m);
            });
        }
        if (ids.isEmpty()) {
            inv.setItem(22, icon(Material.BARRIER, "§7Ninguém tem acesso ainda", List.of("§7Clique em Adicionar.")));
        }
        bottom(m, ids.size());
        put(m, 47, icon(Material.ARROW, "§fVoltar", List.of()), () -> go(m, m.alarm != null ? Mode.ALARM : Mode.ALARMS));
        put(m, 48, icon(Material.EMERALD, "§aAdicionar", List.of("§7Escolha entre os jogadores online.")),
            () -> go(m, Mode.ADD));
        String ownerName = nameOf(m.owner);
        String teamName = teamOf(ownerName);
        List<String> lore = new ArrayList<>();
        lore.add(teamName == null ? "§7" + (m.owner.equals(p.getUniqueId()) ? "Você não está" : ownerName + " não está") + " em nenhum time."
            : "§7Time: §f" + teamName);
        lore.add("§7Ligado: todo mundo do time vê.");
        lore.add("§eClique pra " + (team ? "desligar" : "ligar"));
        boolean on = team;
        put(m, 50, icon(on ? Material.LIME_DYE : Material.GRAY_DYE, (on ? "§a✔ " : "§c✘ ") + "Meu time pode ver", lore), () -> {
            for (AlarmStore.Alarm a : targets) a.team = !on;
            store.saveLater();
            render(m);
        });
        p.openInventory(inv);
    }

    /** Online players' heads, so nobody has to type a name (Bedrock on a phone). */
    private void renderAdd(Menu m) {
        Player p = m.player;
        if (!canManage(p, m.owner)) {
            go(m, Mode.PEOPLE);
            return;
        }
        List<AlarmStore.Alarm> targets = targets(m);
        List<Player> online = new ArrayList<>();
        for (Player o : Bukkit.getOnlinePlayers()) {
            if (o.getUniqueId().equals(m.owner)) continue;
            boolean all = !targets.isEmpty();
            for (AlarmStore.Alarm a : targets) all &= a.access.contains(o.getUniqueId());
            if (!all) online.add(o);
        }
        online.sort(Comparator.comparing(o -> o.getName().toLowerCase(Locale.ROOT)));
        String what = targetName(m, targets);
        Inventory inv = create(m, "Adicionar: " + what + pages(online.size(), m.page));
        List<Player> shown = page(online, m.page);
        for (int i = 0; i < shown.size(); i++) {
            Player o = shown.get(i);
            UUID u = o.getUniqueId();
            String name = o.getName();
            put(m, i, head(u, "§f" + name, List.of("§aClique pra dar acesso")), () -> {
                if (targets.isEmpty()) {
                    p.sendMessage(txt("§c[Alarme] Não tem nenhum alarme pra dar acesso."));
                    return;
                }
                for (AlarmStore.Alarm a : targets) {
                    a.access.add(u);
                    a.accessNames.put(u, name);
                }
                store.saveLater();
                p.sendMessage(txt("§a[Alarme] " + name + " agora tem acesso a " + what + "."));
                go(m, Mode.ACCESS);
            });
        }
        if (online.isEmpty()) {
            inv.setItem(22, icon(Material.BARRIER, "§7Ninguém online pra adicionar", List.of()));
        }
        bottom(m, online.size());
        put(m, 47, icon(Material.ARROW, "§fVoltar", List.of()), () -> go(m, Mode.ACCESS));
        p.openInventory(inv);
    }

    private Inventory create(Menu m, String title) {
        String t = title.length() > 40 ? title.substring(0, 39) + "…" : title;
        m.inventory = Bukkit.createInventory(m, 54, txt("§8" + t));
        return m.inventory;
    }

    /** Bottom row: arrows when there is more than one page, and Fechar. */
    private void bottom(Menu m, int total) {
        for (int s = 45; s < 54; s++) m.inventory.setItem(s, filler());
        int pages = Math.max(1, (total + 44) / 45);
        if (m.page > 0) put(m, 45, icon(Material.ARROW, "§f◀ Página anterior", List.of()), () -> {
            m.page--;
            render(m);
        });
        if (m.page < pages - 1) put(m, 53, icon(Material.ARROW, "§fPróxima página ▶", List.of()), () -> {
            m.page++;
            render(m);
        });
        put(m, 49, icon(Material.BARRIER, "§cFechar", List.of()), () -> m.player.closeInventory());
    }

    private static String pages(int total, int page) {
        int pages = Math.max(1, (total + 44) / 45);
        return pages > 1 ? " (" + (page + 1) + "/" + pages + ")" : "";
    }

    private static <T> List<T> page(List<T> all, int page) {
        int from = Math.min(all.size(), page * 45);
        return List.copyOf(all.subList(from, Math.min(all.size(), from + 45)));
    }

    private void put(Menu m, int slot, ItemStack it, Runnable action) {
        m.inventory.setItem(slot, it);
        if (action != null) m.actions.put(slot, action);
    }

    private List<String> where(Player p, AlarmStore.Alarm a) {
        List<String> out = new ArrayList<>();
        World w = Bukkit.getWorld(a.pos.world());
        out.add("§7" + dimension(w));
        out.add("§7X §f" + a.pos.x() + "  §7Y §f" + a.pos.y() + "  §7Z §f" + a.pos.z());
        if (w != null && w.equals(p.getWorld())) {
            out.add("§7A §f" + (int) Math.round(horizontal(p.getLocation(), a)) + " §7blocos de você");
        }
        return out;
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

    private String nameOf(UUID id) {
        Player online = Bukkit.getPlayer(id);
        if (online != null) return online.getName();
        for (AlarmStore.Alarm a : store.ownedBy(id)) return a.ownerName;
        String n = Bukkit.getOfflinePlayer(id).getName();
        return n == null ? "?" : n;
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
        meta.lore(lore.stream().map(AlarmModule::txt).toList());
        meta.addItemFlags(ItemFlag.values());
        it.setItemMeta(meta);
        return it;
    }

    private static ItemStack filler() {
        return icon(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
    }

    private static ItemStack head(UUID id, String name, List<String> lore) {
        ItemStack it = icon(Material.PLAYER_HEAD, name, lore);
        SkullMeta meta = (SkullMeta) it.getItemMeta();
        Player online = Bukkit.getPlayer(id);
        if (online != null) meta.setPlayerProfile(online.getPlayerProfile());
        else meta.setOwningPlayer(Bukkit.getOfflinePlayer(id));
        it.setItemMeta(meta);
        return it;
    }

    // ------------------------------------------------------------------ locating

    /** Java: the alarm glows through the walls, only for you. Everyone: distance and direction in the action bar. */
    private final class Track {
        final UUID alarm;
        final long until;
        BlockDisplay glow;

        Track(UUID alarm, long until) {
            this.alarm = alarm;
            this.until = until;
        }
    }

    private void locate(Player p, AlarmStore.Alarm a) {
        World w = Bukkit.getWorld(a.pos.world());
        if (w == null || !w.equals(p.getWorld()) || horizontal(p.getLocation(), a) > locateRadius) {
            p.sendMessage(txt("§c[Alarme] Você precisa estar a até " + locateRadius + " blocos do alarme, na mesma dimensão."));
            return;
        }
        p.closeInventory();
        stopTrack(p.getUniqueId(), null);
        Track t = new Track(a.id, System.currentTimeMillis() + LOCATE_MILLIS);
        Block b = w.getBlockAt(a.pos.x(), a.pos.y(), a.pos.z());
        t.glow = w.spawn(b.getLocation(), BlockDisplay.class, d -> {
            d.setBlock(b.getBlockData());
            d.setGlowing(true);
            d.setGlowColorOverride(Color.RED);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setTransformation(new Transformation(new Vector3f(-0.01f), new AxisAngle4f(),
                new Vector3f(1.02f), new AxisAngle4f()));
            d.setViewRange(4f);
            d.setPersistent(false);
            d.setVisibleByDefault(false);
        });
        p.showEntity(plugin, t.glow);
        tracks.put(p.getUniqueId(), t);
        p.sendMessage(txt("§a[Alarme] Localizando §f" + a.name + "§a. Escreva §fC §aou §fCancelar §ano chat pra parar."));
        if (trackTask == null) trackTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickTracks, 1L, 5L);
    }

    private void tickTracks() {
        if (tracks.isEmpty()) {
            if (trackTask != null) trackTask.cancel();
            trackTask = null;
            return;
        }
        long now = System.currentTimeMillis();
        for (Map.Entry<UUID, Track> e : List.copyOf(tracks.entrySet())) {
            Player p = Bukkit.getPlayer(e.getKey());
            Track t = e.getValue();
            AlarmStore.Alarm a = store.get(t.alarm);
            if (p == null) {
                stopTrack(e.getKey(), null);
                continue;
            }
            if (a == null || !a.placed) {
                stopTrack(p.getUniqueId(), "§c[Alarme] O alarme não está mais lá.");
                continue;
            }
            if (!a.pos.world().equals(p.getWorld().getUID())) {
                stopTrack(p.getUniqueId(), "§7[Alarme] Localização cancelada (você mudou de dimensão).");
                continue;
            }
            if (now > t.until) {
                stopTrack(p.getUniqueId(), "§7[Alarme] A localização acabou.");
                continue;
            }
            Location loc = p.getLocation();
            double dist = horizontal(loc, a);
            int dy = a.pos.y() - loc.getBlockY();
            if (dist <= 1.5 && Math.abs(dy) <= 2) {
                stopTrack(p.getUniqueId(), "§a[Alarme] Você chegou no alarme §f" + a.name + "§a.");
                continue;
            }
            String height = dy >= 3 ? " §7(" + dy + " acima)" : dy <= -3 ? " §7(" + (-dy) + " abaixo)" : "";
            p.sendActionBar(txt("§f" + (int) Math.round(dist) + " blocos " + arrow(loc, a) + height
                + " §7; digite C ou Cancelar no chat para cancelar"));
        }
    }

    private void stopTrack(UUID id, String message) {
        Track t = tracks.remove(id);
        if (t == null) return;
        if (t.glow != null) t.glow.remove();
        Player p = Bukkit.getPlayer(id);
        if (p != null && message != null) {
            p.sendActionBar(Component.empty());
            p.sendMessage(txt(message));
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        if (!tracks.containsKey(id)) return;
        String text = PlainTextComponentSerializer.plainText().serialize(e.message()).trim();
        if (!text.equalsIgnoreCase("c") && !text.equalsIgnoreCase("cancelar")) return;
        e.setCancelled(true);
        Bukkit.getScheduler().runTask(plugin, () -> stopTrack(id, "§7[Alarme] Localização cancelada."));
    }

    private static double horizontal(Location l, AlarmStore.Alarm a) {
        double dx = a.pos.x() + 0.5 - l.getX(), dz = a.pos.z() + 0.5 - l.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    /** Where the alarm is compared to where you're looking. */
    private static String arrow(Location l, AlarmStore.Alarm a) {
        double dx = a.pos.x() + 0.5 - l.getX(), dz = a.pos.z() + 0.5 - l.getZ();
        double target = Math.toDegrees(Math.atan2(-dx, dz));
        double rel = ((target - l.getYaw()) % 360 + 540) % 360 - 180;
        String[] arrows = {"↑", "↗", "→", "↘", "↓", "↙", "←", "↖"};
        int i = (int) Math.round(rel / 45.0);
        return arrows[((i % 8) + 8) % 8];
    }

    // ------------------------------------------------------------------ helpers

    private static UUID parse(String s) {
        try {
            return UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static Component txt(String legacy) {
        return LegacyComponentSerializer.legacySection().deserialize(legacy).decoration(TextDecoration.ITALIC, false);
    }
}
