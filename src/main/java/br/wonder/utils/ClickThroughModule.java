package br.wonder.utils;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Right-clicking a wall sign, or an item frame with an item in it, that hangs on a container opens
 * the container. Sneaking keeps the normal behaviour (edit the sign, rotate the frame).
 * /ct turns it on or off for yourself.
 */
final class ClickThroughModule implements Listener, CommandExecutor {

    private final JavaPlugin plugin;
    private final NamespacedKey disabledKey;
    private boolean enabled = true;

    ClickThroughModule(JavaPlugin plugin) {
        this.plugin = plugin;
        this.disabledKey = new NamespacedKey(plugin, "clickthrough_off");
    }

    void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSignClick(PlayerInteractEvent event) {
        if (!enabled || event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND) return;
        Block clicked = event.getClickedBlock();
        if (clicked == null || !(clicked.getBlockData() instanceof WallSign sign)) return;
        Player player = event.getPlayer();
        ItemStack item = event.getItem();
        if (!isActive(player) || isSignTool(item)) return;
        BlockFace facing = sign.getFacing();
        Block target = clicked.getRelative(facing.getOppositeFace());
        if (openThrough(player, target, facing, item)) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFrameClick(PlayerInteractEntityEvent event) {
        if (!enabled || event.getHand() != EquipmentSlot.HAND || !(event.getRightClicked() instanceof ItemFrame frame)) return;
        Player player = event.getPlayer();
        if (!isActive(player)) return;
        ItemStack shown = frame.getItem();
        if (shown == null || shown.getType().isAir()) return; // empty frames stay vanilla
        BlockFace attached = frame.getAttachedFace();
        Block target = frame.getLocation().getBlock().getRelative(attached);
        if (openThrough(player, target, attached.getOppositeFace(), null)) event.setCancelled(true);
    }

    private boolean openThrough(Player player, Block target, BlockFace face, ItemStack item) {
        Material type = target.getType();
        boolean enderChest = type == Material.ENDER_CHEST;
        BlockState state = enderChest ? null : target.getState();
        if (!enderChest && !(state instanceof Container)) return false;

        // let protection plugins decide as if the container itself was clicked
        PlayerInteractEvent check = new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, item, target, face, EquipmentSlot.HAND);
        plugin.getServer().getPluginManager().callEvent(check);
        if (check.useInteractedBlock() == Event.Result.DENY) return false;

        // vanilla: chests do not open with a solid block on top
        if ((enderChest || type == Material.CHEST || type == Material.TRAPPED_CHEST)
            && target.getRelative(BlockFace.UP).getType().isOccluding()) {
            return true;
        }
        if (enderChest) player.openInventory(player.getEnderChest());
        else player.openInventory(((Container) state).getInventory());
        return true;
    }

    private boolean isActive(Player player) {
        return !player.isSneaking() && !player.getPersistentDataContainer().has(disabledKey);
    }

    private static boolean isSignTool(ItemStack item) {
        if (item == null) return false;
        Material type = item.getType();
        return type == Material.INK_SAC || type == Material.GLOW_INK_SAC || type == Material.HONEYCOMB
            || type.name().endsWith("_DYE");
    }

    /** /ct */
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Esse comando é só pra jogadores.");
            return true;
        }
        PersistentDataContainer data = player.getPersistentDataContainer();
        if (data.has(disabledKey)) {
            data.remove(disabledKey);
            player.sendMessage("§aClick Through ativado.");
        } else {
            data.set(disabledKey, PersistentDataType.BYTE, (byte) 1);
            player.sendMessage("§eClick Through desativado. Use /ct pra ativar de novo.");
        }
        return true;
    }
}
