package br.wonder.utils;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.GameRules;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Shulker;
import org.bukkit.entity.Villager;
import org.bukkit.entity.memory.MemoryKey;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Event;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.ExpBottleEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * More tweaks: shulkers drop 1 or 2 shells, loose leaves fall in a couple of seconds, a hoe
 * harvests and replants mature crops, a paper finds a villager's workstation, and glass bottles
 * store experience at an enchanting table.
 */
final class FarmTweaksModule implements Listener {

    /** Crop → what gets replanted (one less of it drops). */
    private static final Map<Material, Material> CROPS = Map.of(
        Material.WHEAT, Material.WHEAT_SEEDS,
        Material.CARROTS, Material.CARROT,
        Material.POTATOES, Material.POTATO,
        Material.BEETROOTS, Material.BEETROOT_SEEDS,
        Material.NETHER_WART, Material.NETHER_WART);
    private static final int BOTTLE_COST = 10, BOTTLE_XP = 9;
    private static final int VILLAGER_TICKS = 60, STEP = 5;

    private final Plugin plugin;
    private final Locator locator;
    private final NamespacedKey bottleKey;
    private boolean shulkers, leaves, harvest, villagers, bottles;

    private final Set<Long> leafQueue = new HashSet<>();

    private final class Search {
        UUID villager;
        int ticks;
        boolean done;
    }

    private final Map<UUID, Search> searches = new HashMap<>();
    private BukkitTask villagerTask;

    FarmTweaksModule(Plugin plugin, Locator locator) {
        this.plugin = plugin;
        this.locator = locator;
        this.bottleKey = new NamespacedKey(plugin, "xp_guardado");
    }

    void configure(boolean enabled, boolean shulkers, boolean leaves, boolean harvest, boolean villagers, boolean bottles) {
        this.shulkers = enabled && shulkers;
        this.leaves = enabled && leaves;
        this.harvest = enabled && harvest;
        this.villagers = enabled && villagers;
        this.bottles = enabled && bottles;
        if (this.villagers && villagerTask == null) {
            villagerTask = Bukkit.getScheduler().runTaskTimer(plugin, this::villagerTick, STEP, STEP);
        } else if (!this.villagers && villagerTask != null) {
            villagerTask.cancel();
            villagerTask = null;
            searches.clear();
        }
    }

    void stop() {
        if (villagerTask != null) villagerTask.cancel();
        villagerTask = null;
        searches.clear();
    }

    // ------------------------------------------------------------------ shulker shells

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onShulkerDeath(EntityDeathEvent e) {
        if (!shulkers || !(e.getEntity() instanceof Shulker s)) return;
        if (Boolean.FALSE.equals(s.getWorld().getGameRuleValue(GameRules.MOB_DROPS))) return;
        e.getDrops().removeIf(it -> it != null && it.getType() == Material.SHULKER_SHELL);
        int looting = 0;
        Player killer = s.getKiller();
        if (killer != null) looting = killer.getInventory().getItemInMainHand().getEnchantmentLevel(Enchantment.LOOTING);
        double two = Math.min(1.0, 0.5 + 0.1 * looting);
        e.getDrops().add(new ItemStack(Material.SHULKER_SHELL, ThreadLocalRandom.current().nextDouble() < two ? 2 : 1));
    }

    // ------------------------------------------------------------------ leaves

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLogBreak(BlockBreakEvent e) {
        if (!leaves || !Tag.LOGS.isTagged(e.getBlock().getType())) return;
        Block center = e.getBlock();
        // the leaves notice the log is gone over a few ticks, so look a few times
        for (long delay : new long[] {5, 15, 30, 50}) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> scanLeaves(center), delay);
        }
    }

    private void scanLeaves(Block center) {
        World w = center.getWorld();
        int r = 6;
        for (int dx = -r; dx <= r; dx++) for (int dy = -r; dy <= r; dy++) for (int dz = -r; dz <= r; dz++) {
            int y = center.getY() + dy;
            if (y < w.getMinHeight() || y >= w.getMaxHeight()) continue;
            Block b = w.getBlockAt(center.getX() + dx, y, center.getZ() + dz);
            if (!loose(b)) continue;
            long id = b.getBlockKey();
            if (!leafQueue.add(id)) continue;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                leafQueue.remove(id);
                if (!loose(b)) return;
                LeavesDecayEvent ev = new LeavesDecayEvent(b);
                Bukkit.getPluginManager().callEvent(ev);
                if (!ev.isCancelled()) b.breakNaturally(true);
            }, 1 + ThreadLocalRandom.current().nextInt(40));
        }
    }

    private static boolean loose(Block b) {
        return Tag.LEAVES.isTagged(b.getType()) && b.getBlockData() instanceof Leaves l
            && !l.isPersistent() && l.getDistance() >= 7;
    }

    // ------------------------------------------------------------------ hoe harvest

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onHarvest(PlayerInteractEvent e) {
        if (!harvest || e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND) return;
        if (e.useInteractedBlock() == Event.Result.DENY) return;
        Block b = e.getClickedBlock();
        Material seed = b == null ? null : CROPS.get(b.getType());
        if (seed == null) return;
        Player p = e.getPlayer();
        ItemStack hoe = p.getInventory().getItemInMainHand();
        if (!Tag.ITEMS_HOES.isTagged(hoe.getType())) return;
        if (!(b.getBlockData() instanceof Ageable age) || age.getAge() < age.getMaximumAge()) return; // only ripe ones
        e.setCancelled(true);
        // protection plugins answer to a normal block break
        BlockBreakEvent test = new BlockBreakEvent(b, p);
        Bukkit.getPluginManager().callEvent(test);
        if (test.isCancelled()) return;

        BlockData before = b.getBlockData();
        List<ItemStack> drops = List.copyOf(b.getDrops(hoe, p));
        Ageable fresh = (Ageable) before.clone();
        fresh.setAge(0);
        b.setBlockData(fresh);
        boolean took = false;
        Location at = b.getLocation().add(0.5, 0.3, 0.5);
        for (ItemStack it : drops) {
            if (!took && it.getType() == seed) {
                took = true;
                if (it.getAmount() <= 1) continue;
                it.setAmount(it.getAmount() - 1);
            }
            b.getWorld().dropItemNaturally(at, it);
        }
        b.getWorld().playSound(at, before.getSoundGroup().getBreakSound(), 1f, 1f);
        b.getWorld().spawnParticle(Particle.BLOCK, at, 12, 0.25, 0.2, 0.25, before);
        if (p.getGameMode() != GameMode.CREATIVE) p.damageItemStack(EquipmentSlot.HAND, 1);
        p.swingMainHand();
    }

    // ------------------------------------------------------------------ villager workstation

    /** Holding a paper and sneaking next to a villager for 3 seconds shows where it works. */
    private void villagerTick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            boolean sneaking = p.isSneaking() || p.getCurrentInput().isSneak();
            boolean paper = p.getInventory().getItemInMainHand().getType() == Material.PAPER;
            Search s = searches.get(p.getUniqueId());
            if (!sneaking || !paper || p.getGameMode() == GameMode.SPECTATOR) {
                if (s != null) {
                    searches.remove(p.getUniqueId());
                    if (!s.done && s.ticks > 0) p.sendActionBar(Component.empty());
                }
                continue;
            }
            Villager v = nearestVillager(p);
            if (v == null) {
                if (s != null && !s.done) {
                    s.ticks = 0;
                    s.villager = null;
                }
                continue;
            }
            if (s == null) {
                s = new Search();
                searches.put(p.getUniqueId(), s);
            }
            if (s.done) continue; // let go of sneak to look again
            if (!v.getUniqueId().equals(s.villager)) {
                s.villager = v.getUniqueId();
                s.ticks = 0;
            }
            s.ticks += STEP;
            if (s.ticks < VILLAGER_TICKS) {
                int filled = s.ticks * 10 / VILLAGER_TICKS;
                p.sendActionBar(txt("§eProcurando o bloco de trabalho §a" + "|".repeat(filled) + "§8" + "|".repeat(10 - filled)));
                continue;
            }
            s.done = true;
            showWorkstation(p, v);
        }
    }

    private static Villager nearestVillager(Player p) {
        Villager best = null;
        double bestDist = 3.0 * 3.0;
        for (Entity e : p.getNearbyEntities(3, 2, 3)) {
            if (!(e instanceof Villager v)) continue;
            double d = v.getLocation().distanceSquared(p.getLocation());
            if (d <= bestDist) {
                best = v;
                bestDist = d;
            }
        }
        return best;
    }

    private void showWorkstation(Player p, Villager v) {
        Location site = v.getMemory(MemoryKey.JOB_SITE);
        if (site == null || site.getWorld() == null || !site.getWorld().equals(p.getWorld())) {
            p.sendActionBar(Component.empty());
            p.sendMessage(txt("§7[Aldeão] Esse aldeão não tem bloco de trabalho."));
            p.playSound(v, Sound.ENTITY_VILLAGER_NO, 1f, 1f);
            return;
        }
        Block b = site.getBlock();
        String name = blockName(b.getType());
        p.sendMessage(txt("§a[Aldeão] Bloco de trabalho: §f" + name + " §aem §e" + b.getX() + " " + b.getY() + " " + b.getZ()));
        p.playSound(v, Sound.ENTITY_VILLAGER_YES, 1f, 1f);
        locator.start(p, b, "§e" + name, Color.LIME, () -> b.getType() != Material.AIR);
        // particles too, because Bedrock doesn't show the glow
        Location at = b.getLocation().add(0.5, 0.5, 0.5);
        int[] left = {20};
        Bukkit.getScheduler().runTaskTimer(plugin, task -> {
            if (!p.isOnline() || left[0]-- <= 0) {
                task.cancel();
                return;
            }
            p.spawnParticle(Particle.HAPPY_VILLAGER, at, 8, 0.4, 0.4, 0.4, 0);
        }, 0L, 10L);
    }

    private static String blockName(Material m) {
        return switch (m) {
            case COMPOSTER -> "Composteira";
            case BLAST_FURNACE -> "Alto-forno";
            case SMOKER -> "Defumador";
            case CARTOGRAPHY_TABLE -> "Mesa de cartografia";
            case BREWING_STAND -> "Suporte de poções";
            case BARREL -> "Barril";
            case FLETCHING_TABLE -> "Mesa de flechas";
            case CAULDRON, WATER_CAULDRON, LAVA_CAULDRON, POWDER_SNOW_CAULDRON -> "Caldeirão";
            case LECTERN -> "Atril";
            case STONECUTTER -> "Cortador de pedras";
            case LOOM -> "Tear";
            case SMITHING_TABLE -> "Mesa de ferraria";
            case GRINDSTONE -> "Rebolo";
            default -> m.name().toLowerCase().replace('_', ' ');
        };
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        searches.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ bottled experience

    @EventHandler(priority = EventPriority.HIGH)
    public void onBottle(PlayerInteractEvent e) {
        if (!bottles || e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        if (e.getClickedBlock().getType() != Material.ENCHANTING_TABLE) return;
        ItemStack hand = e.getItem();
        if (hand == null || hand.getType() != Material.GLASS_BOTTLE || e.getHand() == null) return;
        Player p = e.getPlayer();
        if (!p.isSneaking() && !p.getCurrentInput().isSneak()) return;
        e.setCancelled(true);
        int total = p.calculateTotalExperiencePoints();
        if (total < BOTTLE_COST) {
            p.sendActionBar(txt("§cPrecisa de " + BOTTLE_COST + " pontos de XP pra encher um frasco."));
            return;
        }
        p.setExperienceLevelAndProgress(total - BOTTLE_COST);
        if (p.getGameMode() != GameMode.CREATIVE) {
            hand.setAmount(hand.getAmount() - 1);
            p.getInventory().setItem(e.getHand(), hand.getAmount() <= 0 ? null : hand);
        }
        for (ItemStack over : p.getInventory().addItem(bottle()).values()) p.getWorld().dropItem(p.getLocation(), over);
        p.playSound(p, Sound.ITEM_BOTTLE_FILL, 1f, 1.2f);
    }

    private ItemStack bottle() {
        ItemStack it = new ItemStack(Material.EXPERIENCE_BOTTLE);
        ItemMeta meta = it.getItemMeta();
        meta.lore(List.of(txt("§7Guarda " + BOTTLE_XP + " pontos de XP")));
        meta.getPersistentDataContainer().set(bottleKey, PersistentDataType.INTEGER, BOTTLE_XP);
        it.setItemMeta(meta);
        return it;
    }

    /** Bottles filled at the table give back exactly what they hold. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onBottleBreak(ExpBottleEvent e) {
        ItemStack it = e.getEntity().getItem();
        if (!it.hasItemMeta()) return;
        Integer xp = it.getItemMeta().getPersistentDataContainer().get(bottleKey, PersistentDataType.INTEGER);
        if (xp != null) e.setExperience(xp);
    }

    private static Component txt(String legacy) {
        return LegacyComponentSerializer.legacySection().deserialize(legacy).decoration(TextDecoration.ITALIC, false);
    }
}
