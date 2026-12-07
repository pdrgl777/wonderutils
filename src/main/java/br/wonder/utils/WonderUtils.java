package br.wonder.utils;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Wonder Utils: small quality-of-life features for the server, each one switchable in config.yml.
 * Everything runs on the server, so it works the same for Java and Bedrock (Geyser) players.
 */
public final class WonderUtils extends JavaPlugin implements CommandExecutor {

    private ClickThroughModule clickThrough;
    private ChestReachModule chestReach;
    private DropProtectModule dropProtect;
    private PortableModule portable;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        clickThrough = new ClickThroughModule(this);
        chestReach = new ChestReachModule(this);
        dropProtect = new DropProtectModule();
        getServer().getPluginManager().registerEvents(clickThrough, this);
        getServer().getPluginManager().registerEvents(dropProtect, this);
        portable = new PortableModule(this);
        getServer().getPluginManager().registerEvents(portable, this);
        loadSettings();

        PluginCommand ct = getCommand("clickthrough");
        if (ct != null) ct.setExecutor(clickThrough);
        PluginCommand main = getCommand("wonderutils");
        if (main != null) main.setExecutor(this);
    }

    @Override
    public void onDisable() {
        if (chestReach != null) chestReach.stop();
        if (portable != null) portable.closeAll();
    }

    private void loadSettings() {
        clickThrough.setEnabled(getConfig().getBoolean("click-through.ativado", true));
        dropProtect.configure(
            getConfig().getBoolean("protecao-de-drop.ativado", true),
            getConfig().getBoolean("protecao-de-drop.arco-e-besta.ativado", true),
            getConfig().getInt("protecao-de-drop.arco-e-besta.mais-de-x-encantamentos", 2),
            getConfig().getBoolean("protecao-de-drop.ferramentas.ativado", true),
            getConfig().getInt("protecao-de-drop.ferramentas.mais-de-x-encantamentos", 3),
            getConfig().getBoolean("protecao-de-drop.itens-renomeados", true),
            getConfig().getDouble("protecao-de-drop.tempo-para-confirmar", 3.0),
            getConfig().getString("protecao-de-drop.mensagem", null),
            getConfig().getStringList("protecao-de-drop.itens"));
        java.util.Map<PortableModule.Kind, Boolean> kinds = new java.util.EnumMap<>(PortableModule.Kind.class);
        String b = "blocos-portateis.blocos.";
        kinds.put(PortableModule.Kind.SHULKER, getConfig().getBoolean(b + "shulker-box", true));
        kinds.put(PortableModule.Kind.ENDER_CHEST, getConfig().getBoolean(b + "bau-do-ender", true));
        kinds.put(PortableModule.Kind.CRAFTING, getConfig().getBoolean(b + "mesa-de-trabalho", true));
        kinds.put(PortableModule.Kind.ENCHANTING, getConfig().getBoolean(b + "mesa-de-encantamento", true));
        kinds.put(PortableModule.Kind.ANVIL, getConfig().getBoolean(b + "bigorna", true));
        kinds.put(PortableModule.Kind.GRINDSTONE, getConfig().getBoolean(b + "rebolo", true));
        kinds.put(PortableModule.Kind.STONECUTTER, getConfig().getBoolean(b + "cortador-de-pedras", true));
        kinds.put(PortableModule.Kind.SMITHING, getConfig().getBoolean(b + "mesa-de-ferraria", true));
        kinds.put(PortableModule.Kind.CARTOGRAPHY, getConfig().getBoolean(b + "mesa-de-cartografia", true));
        kinds.put(PortableModule.Kind.LOOM, getConfig().getBoolean(b + "tear", true));
        portable.configure(
            getConfig().getBoolean("blocos-portateis.ativado", true),
            getConfig().getBoolean("blocos-portateis.clicar-no-ar", true),
            getConfig().getBoolean("blocos-portateis.clicar-no-inventario", true),
            kinds);

        chestReach.stop();
        if (getConfig().getBoolean("alcance-de-bau.ativado", true)) {
            double reach = getConfig().getDouble("alcance-de-bau.alcance", 6.0);
            int interval = getConfig().getInt("alcance-de-bau.intervalo-ticks", 4);
            chestReach.start(Math.max(1, Math.min(10, reach)), Math.max(1, interval));
        }
    }

    /** /wonderutils reload */
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            reloadConfig();
            loadSettings();
            sender.sendMessage("§a[Wonder Utils] Config recarregada.");
            return true;
        }
        sender.sendMessage("§e[Wonder Utils] Use /wonderutils reload");
        return true;
    }
}
