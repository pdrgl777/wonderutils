package br.wonder.utils;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.RayTraceResult;

/**
 * Longer reach only for containers.
 *
 * Every few ticks it checks, for each player, which block they are aiming at (a single short ray,
 * very cheap). While that block is a container, a temporary bonus is added to the player's
 * block_interaction_range attribute; as soon as they look away, the bonus is removed, so breaking
 * and placing other blocks keeps the normal reach. The attribute only changes when the aim moves
 * on or off a container, so almost nothing is sent over the network.
 */
final class ChestReachModule implements Runnable {

    private final JavaPlugin plugin;
    private final NamespacedKey key;
    private BukkitTask task;
    private double reach = 6.0;

    ChestReachModule(JavaPlugin plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "alcance_bau");
    }

    void start(double reach, int intervalTicks) {
        this.reach = reach;
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, this, 1L, intervalTicks);
    }

    void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            AttributeInstance inst = p.getAttribute(Attribute.BLOCK_INTERACTION_RANGE);
            if (inst != null && inst.getModifier(key) != null) inst.removeModifier(key);
        }
    }

    @Override
    public void run() {
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            AttributeInstance inst = p.getAttribute(Attribute.BLOCK_INTERACTION_RANGE);
            if (inst == null) continue;
            boolean want = aimingAtContainer(p);
            boolean has = inst.getModifier(key) != null;
            if (want && !has) {
                double bonus = Math.max(0, reach - inst.getBaseValue());
                if (bonus > 0) inst.addTransientModifier(new AttributeModifier(key, bonus, AttributeModifier.Operation.ADD_NUMBER));
            } else if (!want && has) {
                inst.removeModifier(key);
            }
        }
    }

    private boolean aimingAtContainer(Player p) {
        RayTraceResult hit = p.rayTraceBlocks(reach);
        if (hit == null) return false;
        Block b = hit.getHitBlock();
        if (b == null) return false;
        if (b.getType() == Material.ENDER_CHEST) return true;
        // getState(false) reads the block without copying its inventory
        return b.getState(false) instanceof Container;
    }
}
