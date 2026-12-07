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

    @Override
    public void onEnable() {
        saveDefaultConfig();
        clickThrough = new ClickThroughModule(this);
        chestReach = new ChestReachModule(this);
        dropProtect = new DropProtectModule();
        getServer().getPluginManager().registerEvents(clickThrough, this);
        getServer().getPluginManager().registerEvents(dropProtect, this);
        loadSettings();

        PluginCommand ct = getCommand("clickthrough");
        if (ct != null) ct.setExecutor(clickThrough);
        PluginCommand main = getCommand("wonderutils");
        if (main != null) main.setExecutor(this);
    }

    @Override
    public void onDisable() {
        if (chestReach != null) chestReach.stop();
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
