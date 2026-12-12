package br.wonder.utils;

import io.papermc.paper.datacomponent.DataComponentTypes;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.Skull;
import org.bukkit.block.data.type.CaveVines;
import org.bukkit.block.data.type.CaveVinesPlant;
import org.bukkit.block.data.type.GlowLichen;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFertilizeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

/**
 * Small tweaks: heads keep their name and lore after being placed and broken, bone meal on moss
 * can grow glow lichen, spore blossoms and cave vines, experience goes straight to the nearest
 * player (Mending still repairs).
 */
final class TweaksModule implements Listener {

    private final Plugin plugin;
    private final NamespacedKey headKey;
    private boolean heads, moss, xp;
    private double xpRadius = 16;

    TweaksModule(Plugin plugin) {
        this.plugin = plugin;
        this.headKey = new NamespacedKey(plugin, "item_da_cabeca");
    }

    void configure(boolean enabled, boolean heads, boolean moss, boolean xp, int xpRadius) {
        this.heads = enabled && heads;
        this.moss = enabled && moss;
        this.xp = enabled && xp;
        this.xpRadius = xpRadius;
    }

    // ------------------------------------------------------------------ heads keep their lore

    private static boolean isHead(Material m) {
        String n = m.name();
        return n.endsWith("_HEAD") || n.endsWith("_SKULL");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlaceHead(BlockPlaceEvent e) {
        if (!heads) return;
        ItemStack it = e.getItemInHand();
        if (!isHead(it.getType()) || !it.hasItemMeta()) return;
        ItemMeta meta = it.getItemMeta();
        if (!meta.hasLore() && !meta.hasCustomName() && meta.getPersistentDataContainer().isEmpty()) return;
        byte[] data = it.asOne().serializeAsBytes();
        Block b = e.getBlockPlaced();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (b.getState() instanceof Skull s) {
                s.getPersistentDataContainer().set(headKey, PersistentDataType.BYTE_ARRAY, data);
                s.update(true, false);
            }
        });
    }

    private ItemStack storedHead(BlockState state) {
        if (!(state instanceof Skull s)) return null;
        byte[] data = s.getPersistentDataContainer().get(headKey, PersistentDataType.BYTE_ARRAY);
        if (data == null) return null;
        try {
            return ItemStack.deserializeBytes(data);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHeadDrop(BlockDropItemEvent e) {
        ItemStack stored = storedHead(e.getBlockState());
        if (stored == null) return;
        for (Item drop : e.getItems()) {
            if (isHead(drop.getItemStack().getType())) {
                drop.setItemStack(stored);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) {
        explode(e.blockList());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        explode(e.blockList());
    }

    /** Blown up heads drop the saved item too. */
    private void explode(List<Block> blocks) {
        for (Iterator<Block> it = blocks.iterator(); it.hasNext(); ) {
            Block b = it.next();
            if (!isHead(b.getType())) continue;
            ItemStack stored = storedHead(b.getState());
            if (stored == null) continue;
            it.remove();
            b.setType(Material.AIR, false);
            b.getWorld().dropItemNaturally(b.getLocation().add(0.5, 0.25, 0.5), stored);
        }
    }

    // ------------------------------------------------------------------ moss

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFertilize(BlockFertilizeEvent e) {
        if (!moss || e.getBlock().getType() != Material.MOSS_BLOCK) return;
        List<Block> spots = new ArrayList<>();
        spots.add(e.getBlock());
        for (BlockState s : e.getBlocks()) if (s.getType() == Material.MOSS_BLOCK) spots.add(s.getBlock());
        Bukkit.getScheduler().runTask(plugin, () -> {
            ThreadLocalRandom rnd = ThreadLocalRandom.current();
            for (Block b : spots) {
                if (b.getType() != Material.MOSS_BLOCK) continue;
                Block up = b.getRelative(BlockFace.UP), down = b.getRelative(BlockFace.DOWN);
                if (up.getType().isAir() && rnd.nextDouble() < 0.15) {
                    up.setType(Material.GLOW_LICHEN, false);
                    if (up.getBlockData() instanceof GlowLichen gl) {
                        gl.setFace(BlockFace.DOWN, true);
                        up.setBlockData(gl, false);
                    }
                }
                if (down.getType().isAir() && rnd.nextDouble() < 0.25) {
                    if (rnd.nextBoolean()) down.setType(Material.SPORE_BLOSSOM, false);
                    else vines(down, 1 + rnd.nextInt(3), rnd);
                }
            }
        });
    }

    private static void vines(Block top, int length, ThreadLocalRandom rnd) {
        int n = 0;
        while (n < length && top.getRelative(BlockFace.DOWN, n).getType().isAir()) n++;
        for (int i = 0; i < n; i++) {
            Block b = top.getRelative(BlockFace.DOWN, i);
            boolean tip = i == n - 1;
            b.setType(tip ? Material.CAVE_VINES : Material.CAVE_VINES_PLANT, false);
            boolean berries = rnd.nextDouble() < 0.3;
            if (b.getBlockData() instanceof CaveVines cv) {
                cv.setBerries(berries);
                b.setBlockData(cv, false);
            } else if (b.getBlockData() instanceof CaveVinesPlant cp) {
                cp.setBerries(berries);
                b.setBlockData(cp, false);
            }
        }
    }

    // ------------------------------------------------------------------ experience

    /** The orb never shows up: its experience goes to the nearest player, through Mending first. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onOrb(EntitySpawnEvent e) {
        if (!xp || !(e.getEntity() instanceof ExperienceOrb orb)) return;
        Player best = null;
        double bestDist = xpRadius * xpRadius;
        for (Player p : orb.getWorld().getPlayers()) {
            if (p.isDead() || p.getGameMode() == GameMode.SPECTATOR) continue;
            double d = p.getLocation().distanceSquared(orb.getLocation());
            if (d <= bestDist) {
                best = p;
                bestDist = d;
            }
        }
        if (best == null) return;
        int amount = orb.getExperience() * Math.max(1, orb.getCount());
        if (amount <= 0) return;
        e.setCancelled(true);
        best.giveExp(amount, true);
        best.playSound(best, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.1f,
            0.55f + ThreadLocalRandom.current().nextFloat() * 0.7f);
    }

    // ------------------------------------------------------------------ old stackable totems

    /**
     * Stackable totems were taken out (on Bedrock a stack got stuck in its slot). Totems stacked while
     * it was on go back to one per slot; whatever doesn't fit drops at the player's feet.
     */
    @SuppressWarnings("UnstableApiUsage")
    private static void unstackTotems(Player p, Inventory inv) {
        ItemStack[] contents = inv.getContents();
        int extra = 0;
        for (int i = 0; i < contents.length; i++) {
            ItemStack it = contents[i];
            if (it == null || it.getType() != Material.TOTEM_OF_UNDYING
                || !it.isDataOverridden(DataComponentTypes.MAX_STACK_SIZE)) continue;
            extra += it.getAmount() - 1;
            it.resetData(DataComponentTypes.MAX_STACK_SIZE);
            it.setAmount(1);
            inv.setItem(i, it);
        }
        for (int i = 0; i < extra; i++) {
            for (ItemStack over : inv.addItem(new ItemStack(Material.TOTEM_OF_UNDYING)).values()) {
                p.getWorld().dropItem(p.getLocation(), over);
            }
        }
    }

    @EventHandler
    public void onJoinTotems(PlayerJoinEvent e) {
        unstackTotems(e.getPlayer(), e.getPlayer().getInventory());
        unstackTotems(e.getPlayer(), e.getPlayer().getEnderChest());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent e) {
        if (!(e.getPlayer() instanceof Player p)) return;
        unstackTotems(p, e.getInventory());
        unstackTotems(p, p.getInventory());
    }
}
