package br.wonder.utils;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.entity.ItemFrame;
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
 *
 * A wall sign or an item frame hanging on the container counts as the container (Click Through
 * opens it from there). Item frames are entities, which have their own, shorter reach
 * (entity_interaction_range), so while aiming at one of those that gets the bonus too.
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
            apply(p.getAttribute(Attribute.BLOCK_INTERACTION_RANGE), false);
            apply(p.getAttribute(Attribute.ENTITY_INTERACTION_RANGE), false);
        }
    }

    @Override
    public void run() {
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            Aim aim = aim(p);
            apply(p.getAttribute(Attribute.BLOCK_INTERACTION_RANGE), aim != Aim.NONE);
            apply(p.getAttribute(Attribute.ENTITY_INTERACTION_RANGE), aim == Aim.FRAME);
        }
    }

    private void apply(AttributeInstance inst, boolean want) {
        if (inst == null) return;
        boolean has = inst.getModifier(key) != null;
        if (want && !has) {
            double bonus = Math.max(0, reach - inst.getBaseValue());
            if (bonus > 0) inst.addTransientModifier(new AttributeModifier(key, bonus, AttributeModifier.Operation.ADD_NUMBER));
        } else if (!want && has) {
            inst.removeModifier(key);
        }
    }

    private enum Aim { NONE, BLOCK, FRAME }

    /** What the player is aiming at: a container (or a sign on one), a frame on one, or neither. */
    private Aim aim(Player p) {
        Location eye = p.getEyeLocation();
        // same ray as before, but item frames stop it too (they sit in front of the block)
        RayTraceResult hit = p.getWorld().rayTrace(eye, eye.getDirection(), reach, FluidCollisionMode.NEVER, false, 0.0,
            e -> e instanceof ItemFrame);
        if (hit == null) return Aim.NONE;
        if (hit.getHitEntity() instanceof ItemFrame frame) {
            // an empty frame isn't Click Through (clicking it puts the item in), so it keeps vanilla reach
            if (frame.getItem().getType().isAir()) return Aim.NONE;
            Block behind = frame.getLocation().getBlock().getRelative(frame.getAttachedFace());
            return isContainer(behind) ? Aim.FRAME : Aim.NONE;
        }
        Block b = hit.getHitBlock();
        if (b == null) return Aim.NONE;
        if (b.getBlockData() instanceof WallSign sign) b = b.getRelative(sign.getFacing().getOppositeFace());
        return isContainer(b) ? Aim.BLOCK : Aim.NONE;
    }

    private static boolean isContainer(Block b) {
        if (b.getType() == Material.ENDER_CHEST) return true;
        // getState(false) reads the block without copying its inventory
        return b.getState(false) instanceof Container;
    }
}
