package br.wonder.utils;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.Configuration;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * Wonder Utils: small quality-of-life features for the server, each one switchable in config.yml
 * or in the in-game panel (/wu painel). Everything runs on the server, so it works the same for
 * Java and Bedrock (Geyser) players.
 */
public final class WonderUtils extends JavaPlugin implements TabExecutor {

    private ClickThroughModule clickThrough;
    private ChestReachModule chestReach;
    private DropProtectModule dropProtect;
    private PortableModule portable;
    private CraftActionsModule craftActions;
    private HeadsModule heads;
    private AlarmModule alarms;
    private ExtraRecipesModule recipes;
    private TweaksModule tweaks;
    private Locator locator;
    private GravesModule graves;
    private ReviveModule revive;
    private FarmTweaksModule farm;
    private PortalsModule portals;
    private ChunkLoaderModule loaders;
    private CarryModule carry;
    private UpdaterModule updater;
    private PanelModule panel;
    private BukkitTask pendingSave;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        addMissingOptions();
        clickThrough = new ClickThroughModule(this);
        chestReach = new ChestReachModule(this);
        dropProtect = new DropProtectModule(this);
        portable = new PortableModule(this);
        craftActions = new CraftActionsModule(this);
        heads = new HeadsModule(this);
        alarms = new AlarmModule(this);
        recipes = new ExtraRecipesModule(this);
        tweaks = new TweaksModule(this);
        locator = new Locator(this);
        graves = new GravesModule(this, locator);
        revive = new ReviveModule(this);
        farm = new FarmTweaksModule(this, locator);
        portals = new PortalsModule(this);
        loaders = new ChunkLoaderModule(this, locator);
        carry = new CarryModule(this);
        updater = new UpdaterModule(this);
        panel = new PanelModule(this);
        getServer().getPluginManager().registerEvents(clickThrough, this);
        getServer().getPluginManager().registerEvents(dropProtect, this);
        getServer().getPluginManager().registerEvents(portable, this);
        getServer().getPluginManager().registerEvents(craftActions, this);
        getServer().getPluginManager().registerEvents(heads, this);
        getServer().getPluginManager().registerEvents(alarms, this);
        getServer().getPluginManager().registerEvents(recipes, this);
        getServer().getPluginManager().registerEvents(tweaks, this);
        getServer().getPluginManager().registerEvents(locator, this);
        getServer().getPluginManager().registerEvents(graves, this);
        getServer().getPluginManager().registerEvents(revive, this);
        getServer().getPluginManager().registerEvents(farm, this);
        getServer().getPluginManager().registerEvents(portals, this);
        getServer().getPluginManager().registerEvents(loaders, this);
        getServer().getPluginManager().registerEvents(carry, this);
        getServer().getPluginManager().registerEvents(updater, this);
        getServer().getPluginManager().registerEvents(panel, this);
        loadSettings();

        PluginCommand ct = getCommand("clickthrough");
        if (ct != null) ct.setExecutor(clickThrough);
        PluginCommand al = getCommand("alarmes");
        if (al != null) {
            al.setExecutor(alarms);
            al.setTabCompleter(alarms);
        }
        PluginCommand ld = getCommand("loaders");
        if (ld != null) {
            ld.setExecutor(loaders);
            ld.setTabCompleter(loaders);
        }
        PluginCommand tb = getCommand("tumbas");
        if (tb != null) {
            tb.setExecutor(graves);
            tb.setTabCompleter(graves);
        }
        PluginCommand main = getCommand("wonderutils");
        if (main != null) {
            main.setExecutor(this);
            main.setTabCompleter(this);
        }
    }

    @Override
    public void onDisable() {
        if (panel != null) panel.closeAll();
        if (chestReach != null) chestReach.stop();
        if (portable != null) portable.closeAll();
        if (heads != null) heads.stop();
        if (alarms != null) alarms.stop();
        if (recipes != null) recipes.stop();
        if (revive != null) revive.stop();
        if (farm != null) farm.stop();
        if (loaders != null) loaders.stop();
        if (carry != null) carry.stop();
        if (graves != null) graves.stop();
        if (locator != null) locator.stopAll();
        if (updater != null) updater.stop();
        flushSave();
    }

    /**
     * A config.yml from an older version doesn't have the options of newer functions: add them,
     * so they show up in the file too. Existing values are never touched.
     */
    private void addMissingOptions() {
        FileConfiguration cfg = getConfig();
        Configuration defs = cfg.getDefaults();
        if (defs == null) return;
        List<String> missing = new ArrayList<>();
        for (String key : defs.getKeys(true)) {
            if (!cfg.contains(key, true)) missing.add(key);
        }
        if (missing.isEmpty()) return;
        for (String key : missing) {
            if (!defs.isConfigurationSection(key)) cfg.set(key, defs.get(key));
        }
        // bring the explanations along too
        for (String key : missing) {
            if (cfg.contains(key, true)) cfg.setComments(key, defs.getComments(key));
        }
        saveConfig();
    }

    private void loadSettings() {
        FileConfiguration c = getConfig();
        clickThrough.setEnabled(c.getBoolean("click-through.ativado", true));
        dropProtect.configure(
            c.getBoolean("protecao-de-drop.ativado", true),
            c.getBoolean("protecao-de-drop.arco-e-besta.ativado", true),
            c.getInt("protecao-de-drop.arco-e-besta.mais-de-x-encantamentos", 2),
            c.getBoolean("protecao-de-drop.ferramentas.ativado", true),
            c.getInt("protecao-de-drop.ferramentas.mais-de-x-encantamentos", 3),
            c.getBoolean("protecao-de-drop.itens-renomeados", true),
            c.getDouble("protecao-de-drop.tempo-para-confirmar", 3.0),
            c.getString("protecao-de-drop.mensagem", null),
            c.getStringList("protecao-de-drop.itens"));
        Map<PortableModule.Kind, Boolean> kinds = new EnumMap<>(PortableModule.Kind.class);
        String b = "blocos-portateis.blocos.";
        kinds.put(PortableModule.Kind.SHULKER, c.getBoolean(b + "shulker-box", true));
        kinds.put(PortableModule.Kind.ENDER_CHEST, c.getBoolean(b + "bau-do-ender", true));
        kinds.put(PortableModule.Kind.CRAFTING, c.getBoolean(b + "mesa-de-trabalho", true));
        kinds.put(PortableModule.Kind.ENCHANTING, c.getBoolean(b + "mesa-de-encantamento", true));
        kinds.put(PortableModule.Kind.ANVIL, c.getBoolean(b + "bigorna", true));
        kinds.put(PortableModule.Kind.GRINDSTONE, c.getBoolean(b + "rebolo", true));
        kinds.put(PortableModule.Kind.STONECUTTER, c.getBoolean(b + "cortador-de-pedras", true));
        kinds.put(PortableModule.Kind.SMITHING, c.getBoolean(b + "mesa-de-ferraria", true));
        kinds.put(PortableModule.Kind.CARTOGRAPHY, c.getBoolean(b + "mesa-de-cartografia", true));
        kinds.put(PortableModule.Kind.LOOM, c.getBoolean(b + "tear", true));
        portable.configure(
            c.getBoolean("blocos-portateis.ativado", true),
            c.getBoolean("blocos-portateis.clicar-no-ar", true),
            c.getBoolean("blocos-portateis.clicar-no-inventario", true),
            kinds);

        Map<CraftActionsModule.Act, Boolean> acts = new EnumMap<>(CraftActionsModule.Act.class);
        for (CraftActionsModule.Act a : CraftActionsModule.Act.values()) {
            acts.put(a, c.getBoolean("acoes-na-grade.acoes." + a.key, true));
        }
        craftActions.configure(
            c.getBoolean("acoes-na-grade.ativado", true),
            Math.max(1, Math.min(64, c.getInt("acoes-na-grade.maximo-por-vez", 64))),
            Math.max(1, Math.min(16, c.getInt("acoes-na-grade.blocos-por-farinha", 8))),
            acts);

        String h = "biblioteca-de-cabecas.";
        heads.configure(
            c.getBoolean(h + "ativado", true),
            c.getBoolean(h + "receita", true),
            Math.max(1, Math.min(8, c.getInt(h + "cabecas-por-receita", 2))),
            Math.max(1, Math.min(45, c.getInt(h + "recentes", 18))),
            c.getBoolean(h + "traducao.ativado", true),
            c.getString(h + "traducao.email", ""),
            c.getString(h + "traducao.deepl-chave", ""));

        String sa = "sensor-de-alarme.";
        alarms.configure(
            c.getBoolean(sa + "ativado", true),
            c.getBoolean(sa + "receita", true),
            Math.max(0, Math.min(100, c.getInt(sa + "limite-por-jogador", 5))),
            Math.max(5, Math.min(600, c.getInt(sa + "intervalo-da-visita", 30))),
            Math.max(10, Math.min(500, c.getInt(sa + "visitas-por-alarme", 100))),
            Math.max(8, Math.min(256, c.getInt(sa + "raio-localizar", 80))),
            c.getString(sa + "fuso-horario", "America/Sao_Paulo"));

        String re = "receitas-extras.";
        recipes.configure(c.getBoolean(re + "ativado", true), new ExtraRecipesModule.Options(
            c.getBoolean(re + "cortador.madeira", true),
            c.getBoolean(re + "cortador.pedra", true),
            c.getBoolean(re + "cortador.cobre", true),
            c.getBoolean(re + "cortador.reciclar", true),
            c.getBoolean(re + "cortador.cascalho", true),
            c.getBoolean(re + "cortador.la", true),
            c.getBoolean(re + "grama-com-semente", true),
            c.getBoolean(re + "couro-de-carne-podre", true),
            c.getBoolean(re + "moldura-invisivel", true),
            c.getBoolean(re + "linha-de-la", true),
            c.getBoolean(re + "verruga-do-nether", true),
            c.getBoolean(re + "gelo", true),
            c.getBoolean(re + "cascalho-de-silex", true),
            c.getBoolean(re + "de-volta-pra-bloco", true)));

        String aj = "ajustes.";
        tweaks.configure(
            c.getBoolean(aj + "ativado", true),
            c.getBoolean(aj + "cabecas-guardam-descricao", true),
            c.getBoolean(aj + "musgo-com-vida", true),
            c.getBoolean(aj + "xp-direto", true),
            Math.max(2, Math.min(64, c.getInt(aj + "xp-direto-raio", 16))));
        farm.configure(
            c.getBoolean(aj + "ativado", true),
            c.getBoolean(aj + "cascas-de-shulker", true),
            c.getBoolean(aj + "folhas-caem-rapido", true),
            c.getBoolean(aj + "colheita-com-enxada", true),
            c.getBoolean(aj + "bloco-do-aldeao", true),
            c.getBoolean(aj + "xp-em-frasco", true));

        String pn = "portais-livres.";
        portals.configure(
            c.getBoolean(pn + "ativado", true),
            Math.max(1, Math.min(4096, c.getInt(pn + "tamanho-maximo", 441))),
            c.getBoolean(pn + "obsidiana-chorona", false));

        String cc = "carregadores-de-chunk.";
        loaders.configure(
            c.getBoolean(cc + "ativado", true),
            Math.max(0, Math.min(100, c.getInt(cc + "limite-por-jogador", 2))));

        String cb = "carregar-bau.";
        carry.configure(
            c.getBoolean(cb + "ativado", true),
            Math.max(1, Math.min(5, c.getInt(cb + "lentidao", 3))),
            c.getBoolean(cb + "bau-de-cobre", true));

        String rv = "reviver.";
        revive.configure(
            c.getBoolean(rv + "ativado", true),
            Math.max(5, Math.min(300, c.getInt(rv + "tempo-caido", 30))),
            Math.max(1, Math.min(30, c.getInt(rv + "tempo-pra-levantar", 5))),
            Math.max(1, Math.min(30, c.getInt(rv + "tempo-pra-desistir", 3))),
            Math.max(1, Math.min(20, c.getInt(rv + "vida-ao-levantar", 10))),
            Math.max(1, Math.min(10, c.getInt(rv + "coracoes-caido", 3))));

        String tu = "tumbas.";
        graves.configure(
            c.getBoolean(tu + "ativado", true),
            Math.max(1, Math.min(100, c.getInt(tu + "limite-por-jogador", 6))),
            Math.max(1, Math.min(1440, c.getInt(tu + "minutos-pra-sumir", 45))),
            Math.max(0, Math.min(60, c.getInt(tu + "minutos-por-explosao", 5))),
            Math.max(1, Math.min(41, c.getInt(tu + "minimo-de-itens", 3))));

        updater.configure(
            c.getBoolean("atualizacao.ativado", true),
            c.getBoolean("atualizacao.baixar-sozinho", true),
            Math.max(1, Math.min(168, c.getInt("atualizacao.checar-a-cada-horas", 6))));

        chestReach.stop();
        if (c.getBoolean("alcance-de-bau.ativado", true)) {
            double reach = c.getDouble("alcance-de-bau.alcance", 6.0);
            int interval = c.getInt("alcance-de-bau.intervalo-ticks", 4);
            chestReach.start(Math.max(1, Math.min(10, reach)), Math.max(1, interval));
        }
    }

    /**
     * Called by the panel: changes the values, applies them right away, writes config.yml a
     * moment later (several quick clicks become one write) and logs who changed what.
     */
    void setOptions(Map<String, Object> values, Player who, String log) {
        List<String> changes = new ArrayList<>();
        for (Map.Entry<String, Object> e : values.entrySet()) {
            Object old = getConfig().get(e.getKey());
            if (old != null && old.equals(e.getValue())) continue;
            getConfig().set(e.getKey(), e.getValue());
            changes.add(e.getKey() + ": " + show(old) + " -> " + show(e.getValue()));
        }
        if (changes.isEmpty()) {
            panel.refreshAll();
            return;
        }
        loadSettings();
        if (log != null) getLogger().info(who.getName() + " " + log + " (painel)");
        else for (String c : changes) getLogger().info(who.getName() + " mudou " + c + " (painel)");
        if (pendingSave == null) pendingSave = getServer().getScheduler().runTaskLater(this, this::flushSave, 20L);
        panel.refreshAll();
    }

    private static String show(Object o) {
        return o instanceof Double d ? PanelModule.fmt(d) : String.valueOf(o);
    }

    private void flushSave() {
        if (pendingSave == null) return;
        pendingSave.cancel();
        pendingSave = null;
        saveConfig();
    }

    /** /wonderutils painel | reload | atualizar */
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String sub = args.length == 0 ? "painel" : args[0].toLowerCase(java.util.Locale.ROOT);
        // OPs and pedrogl777
        if (!PanelModule.isAdmin(sender)) {
            sender.sendMessage("§c[Wonder Utils] Você não tem permissão pra isso.");
            return true;
        }
        switch (sub) {
            case "painel", "panel", "config" -> {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage("O painel só abre dentro do jogo. No console use /wu reload depois de editar o config.yml.");
                    return true;
                }
                panel.open(p);
            }
            case "reload" -> {
                flushSave();
                reloadConfig();
                loadSettings();
                panel.refreshAll();
                sender.sendMessage("§a[Wonder Utils] Config recarregada.");
            }
            case "atualizar", "update" -> updater.checkNow(sender);
            default -> sender.sendMessage("§e[Wonder Utils] Use /" + label + " painel, /" + label + " reload ou /" + label + " atualizar");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        if (args.length != 1) return List.of();
        List<String> out = new ArrayList<>();
        if (!PanelModule.isAdmin(sender)) return List.of();
        for (String s : List.of("painel", "reload", "atualizar")) if (s.startsWith(args[0].toLowerCase(java.util.Locale.ROOT))) out.add(s);
        return out;
    }
}
