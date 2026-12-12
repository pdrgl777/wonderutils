package br.wonder.utils;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.bukkit.Axis;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.Orientable;
import org.bukkit.entity.Entity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.world.PortalCreateEvent;
import org.bukkit.plugin.Plugin;

/**
 * Nether portals of any shape: any closed obsidian frame (crying obsidian too, if turned on) lights
 * up with a flint and steel or a fire charge, up to a size limit. The game only breaks these
 * portals when a block of the frame changes, the same as a normal portal.
 */
final class PortalsModule implements Listener {

    private final Plugin plugin;
    private boolean enabled;
    private int max = 441;
    private boolean crying;

    PortalsModule(Plugin plugin) {
        this.plugin = plugin;
    }

    void configure(boolean enabled, int max, boolean crying) {
        this.enabled = enabled;
        this.max = max;
        this.crying = crying;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent e) {
        if (!enabled) return;
        if (e.getCause() != BlockIgniteEvent.IgniteCause.FLINT_AND_STEEL
            && e.getCause() != BlockIgniteEvent.IgniteCause.FIREBALL) return;
        Block b = e.getBlock();
        if (b.getWorld().getEnvironment() == World.Environment.THE_END) return;
        Entity who = e.getIgnitingEntity();
        // a tick later: if the frame was a normal one, the game has already made the portal
        Bukkit.getScheduler().runTask(plugin, () -> light(b, who));
    }

    private void light(Block start, Entity who) {
        if (!empty(start.getType())) return;
        for (Axis axis : new Axis[] {Axis.X, Axis.Z}) {
            Set<Block> inside = fill(start, axis);
            if (inside == null) continue;
            World w = start.getWorld();
            Orientable data = (Orientable) Material.NETHER_PORTAL.createBlockData();
            data.setAxis(axis);
            List<BlockState> states = new ArrayList<>();
            for (Block b : inside) {
                BlockState s = b.getState();
                s.setBlockData(data);
                states.add(s);
            }
            PortalCreateEvent ev = new PortalCreateEvent(states, w, who, PortalCreateEvent.CreateReason.FIRE);
            Bukkit.getPluginManager().callEvent(ev);
            if (ev.isCancelled()) return;
            for (Block b : inside) b.setBlockData(data, false);
            return;
        }
    }

    /** Everything empty inside the frame, on one plane; null if it isn't closed or is too big. */
    private Set<Block> fill(Block start, Axis axis) {
        Set<Block> seen = new LinkedHashSet<>();
        Deque<Block> todo = new ArrayDeque<>();
        todo.add(start);
        seen.add(start);
        int dx = axis == Axis.X ? 1 : 0, dz = axis == Axis.Z ? 1 : 0;
        World w = start.getWorld();
        while (!todo.isEmpty()) {
            Block b = todo.poll();
            Block[] next = {b.getRelative(dx, 0, dz), b.getRelative(-dx, 0, -dz), b.getRelative(0, 1, 0), b.getRelative(0, -1, 0)};
            for (Block n : next) {
                if (n.getY() < w.getMinHeight() || n.getY() >= w.getMaxHeight()) return null;
                if (seen.contains(n)) continue;
                Material t = n.getType();
                if (frame(t)) continue;
                if (!empty(t)) return null;
                if (seen.size() >= max) return null;
                seen.add(n);
                todo.add(n);
            }
        }
        return seen;
    }

    private boolean frame(Material t) {
        return t == Material.OBSIDIAN || (crying && t == Material.CRYING_OBSIDIAN);
    }

    private static boolean empty(Material t) {
        return t.isAir() || t == Material.FIRE || t == Material.SOUL_FIRE;
    }
}
