package br.wonder.utils;

import io.papermc.paper.event.player.AsyncChatEvent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.configuration.Configuration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/**
 * /wu painel: a chest menu where operators change every option of every function.
 *
 * Pages: the first one lists the functions (icon opens its options, the block below switches it
 * on and off); a function's page lists its options; numbers get their own page with − and +
 * buttons (no right-click or shift needed, so it works on Bedrock touch screens); the item list of
 * the drop protection gets a paged page. Text is typed in chat. Every change is applied at once
 * and written to config.yml.
 *
 * Every click in these screens is cancelled, so no item can ever be taken out of or put into them.
 */
final class PanelModule implements Listener {

    static final String PERMISSION = "wonderutils.admin";
    /** Besides OPs (wonderutils.admin), this player can use every admin command and the panel. */
    private static final String OWNER = "pedrogl777";

    /** OPs, the console and the player pedrogl777. */
    static boolean isAdmin(org.bukkit.command.CommandSender sender) {
        return sender.hasPermission(PERMISSION) || OWNER.equalsIgnoreCase(sender.getName());
    }

    private enum Page { MAIN, SECTION, NUMBER, LIST }

    /** One player's panel. It is also the holder of the screen, so clicks can be recognised. */
    private static final class View implements InventoryHolder {
        final Player player;
        Page page = Page.MAIN;
        Settings.Section section;
        Settings.Option option;
        int listPage;
        String armed;
        final Map<Integer, Runnable> actions = new HashMap<>();
        Inventory inventory;

        View(Player player) {
            this.player = player;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private record Prompt(View view, Consumer<String> onText, long until) {}

    /** The 28 inner slots of a 6-row screen: rows 2 to 5, columns 2 to 8. */
    private static final int[] OPTION_SLOTS = new int[28];
    static {
        int i = 0;
        for (int row = 1; row <= 4; row++) for (int col = 1; col <= 7; col++) OPTION_SLOTS[i++] = row * 9 + col;
    }
    private static final int LIST_PAGE_SIZE = 45;

    private final WonderUtils plugin;
    private final Map<UUID, View> open = new HashMap<>();
    private final Map<UUID, Prompt> prompts = new ConcurrentHashMap<>();

    PanelModule(WonderUtils plugin) {
        this.plugin = plugin;
    }

    void open(Player p) {
        show(new View(p), true);
    }

    /** Re-draws every open panel, so two operators see each other's changes. */
    void refreshAll() {
        for (View v : open.values().toArray(new View[0])) show(v, false);
    }

    void closeAll() {
        prompts.clear();
        for (View v : open.values().toArray(new View[0])) v.player.closeInventory();
        open.clear();
    }

    // ------------------------------------------------------------------ drawing

    private void show(View v, boolean reopen) {
        Player p = v.player;
        if (!p.isOnline()) return;
        int size = switch (v.page) {
            case MAIN -> Settings.SECTIONS.size() <= 9 ? 36 : 54;
            case NUMBER -> 27;
            case SECTION, LIST -> 54;
        };
        String title = switch (v.page) {
            case MAIN -> "Wonder Utils";
            case SECTION -> "Wonder Utils › " + v.section.name();
            case NUMBER -> "Wonder Utils › Mudar valor";
            case LIST -> "Wonder Utils › Itens valiosos";
        };
        if (reopen || v.inventory == null || v.inventory.getSize() != size) {
            v.inventory = Bukkit.createInventory(v, size, Component.text(title));
            reopen = true;
        }
        v.actions.clear();
        ItemStack filler = icon(Material.GRAY_STAINED_GLASS_PANE, " ", List.of(), false);
        for (int i = 0; i < size; i++) v.inventory.setItem(i, filler);
        switch (v.page) {
            case MAIN -> drawMain(v);
            case SECTION -> drawSection(v);
            case NUMBER -> drawNumber(v);
            case LIST -> drawList(v);
        }
        if (reopen) {
            p.openInventory(v.inventory);
            open.put(p.getUniqueId(), v);
        }
    }

    private void put(View v, int slot, ItemStack item, Runnable action) {
        v.inventory.setItem(slot, item);
        if (action != null) v.actions.put(slot, action);
    }

    private void goTo(View v, Page page) {
        v.page = page;
        v.armed = null;
        show(v, true);
    }

    private void putClose(View v, int slot) {
        put(v, slot, icon(Material.BARRIER, "§cFechar", List.of(), false), () -> v.player.closeInventory());
    }

    private void putBack(View v, int slot, Page to) {
        put(v, slot, icon(Material.ARROW, "§fVoltar", List.of(), false), () -> goTo(v, to));
    }

    private void drawMain(View v) {
        put(v, 4, icon(Material.NETHER_STAR, "§6§lWonder Utils", List.of(
            "§7Versão " + plugin.getPluginMeta().getVersion(),
            "",
            "§7Clique num ícone para ver as opções.",
            "§7O bloco embaixo liga e desliga a função."), false), null);

        List<Settings.Section> sections = Settings.SECTIONS;
        // up to 9 functions: one row of icons with the on/off blocks under it; more: two such rows
        int rows = sections.size() <= 9 ? 1 : 2;
        int firstRow = (sections.size() + rows - 1) / rows;
        for (int i = 0; i < sections.size(); i++) {
            int row = i < firstRow ? 0 : 1;
            int n = row == 0 ? firstRow : sections.size() - firstRow;
            int index = row == 0 ? i : i - firstRow;
            int spacing = n <= 5 ? 2 : 1;
            int col = 4 - (n - 1) * spacing / 2 + index * spacing;
            int base = 9 + row * 18;
            Settings.Section s = sections.get(i);
            List<String> lore = new ArrayList<>();
            for (String d : s.desc()) lore.add("§7" + d);
            lore.add("");
            lore.add("§eClique para ver as opções");
            put(v, base + col, icon(s.icon(), "§f§l" + s.name(), lore, false), () -> {
                v.section = s;
                goTo(v, Page.SECTION);
            });
            boolean on = config().getBoolean(s.master());
            put(v, base + 9 + col, icon(on ? Material.LIME_CONCRETE : Material.RED_CONCRETE,
                on ? "§a✔ Ligado" : "§c✘ Desligado",
                List.of("§7" + s.name(), "§eClique para " + (on ? "desligar" : "ligar")), false),
                () -> setValue(v, s.master(), !on, null));
        }
        int last = v.inventory.getSize() - 9;
        putClose(v, last + 4);
        drawRestart(v, last + 8);
    }

    /** Restarts through Paper's own restart (spigot.yml restart-script), after a second click. */
    private void drawRestart(View v, int slot) {
        String script = restartScript();
        List<String> lore = new ArrayList<>(List.of(
            "§7Salva os mundos e reinicia na hora.",
            "§7Se tiver atualização baixada,",
            "§7ela entra nesse reinício.",
            ""));
        if (script != null && new java.io.File(script.split(" ")[0]).isFile()) {
            lore.add("§7Script de reinício: §f" + script);
        } else {
            lore.add("§6O script de reinício " + (script == null ? "" : "§f" + script + " §6") + "não existe.");
            lore.add("§6Sem ele o Paper só desliga. Em hospedagem");
            lore.add("§6o painel costuma ligar de novo sozinho.");
            lore.add("§7(restart-script no spigot.yml)");
        }
        boolean armed = "reiniciar".equals(v.armed);
        if (armed) lore.add(0, "§cTodo mundo vai ser desconectado.");
        put(v, slot, armed
                ? icon(Material.RED_CONCRETE, "§c§lClique de novo para reiniciar", lore, true)
                : icon(Material.REPEATER, "§c§lReiniciar o servidor", lore, false),
            () -> {
                if (!arm(v, "reiniciar")) return;
                v.armed = null;
                plugin.getLogger().info(v.player.getName() + " reiniciou o servidor (painel)");
                Bukkit.restart();
            });
    }

    /** The restart-script line of spigot.yml (read from the file: the old in-memory getter is going away). */
    private static String restartScript() {
        try {
            java.io.File spigotYml = new java.io.File("spigot.yml");
            if (!spigotYml.isFile()) return null;
            String s = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(spigotYml)
                .getString("settings.restart-script");
            return s == null || s.isBlank() ? null : s.trim();
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
    }

    private void drawSection(View v) {
        Settings.Section s = v.section;
        List<String> head = new ArrayList<>();
        for (String d : s.desc()) head.add("§7" + d);
        put(v, 4, icon(s.icon(), "§f§l" + s.name(), head, false), null);

        List<Settings.Option> opts = s.options();
        for (int i = 0; i < opts.size() && i < OPTION_SLOTS.length; i++) {
            Settings.Option o = opts.get(i);
            drawOption(v, OPTION_SLOTS[i], o);
        }

        putBack(v, 45, Page.MAIN);
        boolean armed = "restaurar".equals(v.armed);
        put(v, 49, armed
                ? icon(Material.RED_CONCRETE, "§cClique de novo para confirmar", List.of("§7Todas as opções desta função", "§7voltam para o valor original."), true)
                : icon(Material.BOOK, "§eRestaurar padrão", List.of("§7Volta todas as opções desta função", "§7para o valor original."), false),
            () -> {
                if (!arm(v, "restaurar")) return;
                v.armed = null;
                Map<String, Object> values = new java.util.LinkedHashMap<>();
                for (Settings.Option o : s.options()) values.put(o.path(), defaultOf(o.path()));
                plugin.setOptions(values, v.player, "restaurou o padrão de " + s.name());
            });
        putClose(v, 53);
    }

    private void drawOption(View v, int slot, Settings.Option o) {
        List<String> lore = new ArrayList<>();
        for (String d : o.desc()) lore.add("§7" + d);
        if (!lore.isEmpty()) lore.add("");
        switch (o.type()) {
            case BOOL -> {
                boolean on = config().getBoolean(o.path());
                lore.add("§7Estado: " + (on ? "§aLigado" : "§cDesligado"));
                lore.add("§eClique para " + (on ? "desligar" : "ligar"));
                put(v, slot, icon(o.icon(), (on ? "§a✔ " : "§c✘ ") + o.name(), lore, on),
                    () -> setValue(v, o.path(), !on, null));
            }
            case INT, DOUBLE -> {
                double val = config().getDouble(o.path());
                lore.add("§7Valor: §a" + fmt(val) + " §8(padrão " + fmt(asDouble(defaultOf(o.path()))) + ")");
                lore.add("§eClique para mudar");
                ItemStack it = icon(o.icon(), "§f" + o.name(), lore, false);
                if (o.type() == Settings.Type.INT) it.setAmount((int) Math.max(1, Math.min(64, val)));
                put(v, slot, it, () -> {
                    v.option = o;
                    goTo(v, Page.NUMBER);
                });
            }
            case TEXT -> {
                String cur = config().getString(o.path(), "");
                boolean secret = o.path().endsWith("chave");
                boolean colors = o.path().endsWith("mensagem");
                if (cur.isEmpty()) lore.add("§7Atual: §8(vazio)");
                else if (secret) lore.add("§7Atual: §f•••••" + cur.substring(Math.max(0, cur.length() - 4)));
                else lore.add("§7Atual: §r" + colorize(cur));
                lore.add("§eClique para escrever outro valor no chat");
                if (!colors) lore.add("§7No chat, §fapagar§7 deixa vazio");
                put(v, slot, icon(o.icon(), "§f" + o.name(), lore, false), () -> prompt(v,
                    "Escreva o novo valor de " + o.name().toLowerCase(Locale.ROOT) + "."
                        + (colors ? " Use & para cores e {segundos} para o tempo." : " Escreva apagar para deixar vazio."),
                    text -> setValue(v, o.path(), !colors && text.equalsIgnoreCase("apagar") ? "" : text,
                        secret ? "mudou " + o.path() + " (valor escondido)" : null)));
            }
            case LIST -> {
                lore.add("§7" + config().getStringList(o.path()).size() + " itens na lista");
                lore.add("§eClique para ver e mudar");
                put(v, slot, icon(o.icon(), "§f" + o.name(), lore, false), () -> {
                    v.option = o;
                    v.listPage = 0;
                    goTo(v, Page.LIST);
                });
            }
        }
    }

    private void drawNumber(View v) {
        Settings.Option o = v.option;
        double val = config().getDouble(o.path());
        double def = asDouble(defaultOf(o.path()));
        List<String> head = new ArrayList<>();
        for (String d : o.desc()) head.add("§7" + d);
        head.add("");
        head.add("§7Mínimo " + fmt(o.min()) + ", máximo " + fmt(o.max()));
        put(v, 4, icon(o.icon(), "§f" + o.name(), head, false), null);

        put(v, 10, icon(Material.RED_CONCRETE, "§c§l− " + fmt(o.big()), List.of(), false), () -> step(v, -o.big()));
        put(v, 11, icon(Material.RED_TERRACOTTA, "§c− " + fmt(o.step()), List.of(), false), () -> step(v, -o.step()));
        ItemStack shown = icon(o.icon(), "§a§l" + fmt(val), List.of("§7Padrão: " + fmt(def)), false);
        if (o.type() == Settings.Type.INT) shown.setAmount((int) Math.max(1, Math.min(64, val)));
        put(v, 13, shown, null);
        put(v, 15, icon(Material.LIME_TERRACOTTA, "§a+ " + fmt(o.step()), List.of(), false), () -> step(v, o.step()));
        put(v, 16, icon(Material.LIME_CONCRETE, "§a§l+ " + fmt(o.big()), List.of(), false), () -> step(v, o.big()));

        putBack(v, 18, Page.SECTION);
        put(v, 22, icon(Material.BOOK, "§eRestaurar padrão", List.of("§7Volta para " + fmt(def)), false),
            () -> setValue(v, o.path(), defaultOf(o.path()), null));
        putClose(v, 26);
    }

    private void step(View v, double delta) {
        Settings.Option o = v.option;
        double cur = config().getDouble(o.path());
        double next = Math.round((cur + delta) / o.step()) * o.step();
        next = Math.max(o.min(), Math.min(o.max(), next));
        if (next == cur) return;
        Object value = o.type() == Settings.Type.INT ? (Object) (int) Math.round(next) : (Object) next;
        setValue(v, o.path(), value, null);
    }

    private void drawList(View v) {
        Settings.Option o = v.option;
        List<String> items = config().getStringList(o.path());
        int pages = Math.max(1, (items.size() + LIST_PAGE_SIZE - 1) / LIST_PAGE_SIZE);
        v.listPage = Math.max(0, Math.min(v.listPage, pages - 1));
        int from = v.listPage * LIST_PAGE_SIZE;
        for (int i = 0; i < LIST_PAGE_SIZE && from + i < items.size(); i++) {
            String entry = items.get(from + i);
            String key = "item:" + entry;
            boolean armed = key.equals(v.armed);
            ItemStack it = armed
                ? icon(Material.RED_CONCRETE, "§c" + entry, List.of("§cClique de novo para tirar da lista"), true)
                : icon(iconFor(entry), "§f" + entry, List.of("§7Clique para tirar da lista"), false);
            put(v, i, it, () -> {
                if (!arm(v, key)) return;
                v.armed = null;
                List<String> now = new ArrayList<>(config().getStringList(o.path()));
                if (now.remove(entry)) setValue(v, o.path(), now, "tirou " + entry + " da lista de itens valiosos");
            });
        }

        putBack(v, 45, Page.SECTION);
        if (v.listPage > 0) {
            put(v, 46, icon(Material.ARROW, "§fPágina anterior", List.of(), false), () -> {
                v.listPage--;
                v.armed = null;
                show(v, false);
            });
        }
        put(v, 47, icon(Material.KNOWLEDGE_BOOK, "§eComo adicionar", List.of(
            "§7Clique num item do seu inventário",
            "§7(a parte de baixo da tela)",
            "§7para colocar ele na lista."), false), null);
        put(v, 48, icon(Material.IRON_SWORD, "§aAdicionar o item da mão", List.of(
            "§7Coloca na lista o item que está", "§7na sua mão principal."), false), () -> {
                ItemStack hand = v.player.getInventory().getItemInMainHand();
                if (hand.getType().isAir()) {
                    v.player.sendMessage(txt("§c[Wonder Utils] Você não está segurando nada."));
                    return;
                }
                addToList(v, hand.getType().name());
            });
        put(v, 49, icon(Material.NAME_TAG, "§aAdicionar pelo nome", List.of(
            "§7Escreva o nome em inglês no chat.",
            "§7Aceita * como coringa: §fNETHERITE_*"), false), () -> prompt(v,
                "Escreva o nome do item em inglês, como DIAMOND_SWORD. Use * como coringa, como NETHERITE_*.",
                text -> addToList(v, text)));
        boolean armed = "restaurar".equals(v.armed);
        put(v, 50, armed
                ? icon(Material.RED_CONCRETE, "§cClique de novo para confirmar", List.of("§7A lista volta a ser a original."), true)
                : icon(Material.BOOK, "§eRestaurar lista padrão", List.of("§7A lista volta a ser a original."), false),
            () -> {
                if (!arm(v, "restaurar")) return;
                v.armed = null;
                setValue(v, o.path(), defaultOf(o.path()), "restaurou a lista padrão de itens valiosos");
            });
        if (v.listPage < pages - 1) {
            put(v, 52, icon(Material.ARROW, "§fPróxima página", List.of("§7Página " + (v.listPage + 1) + " de " + pages), false), () -> {
                v.listPage++;
                v.armed = null;
                show(v, false);
            });
        }
        putClose(v, 53);
    }

    private void addToList(View v, String raw) {
        Player p = v.player;
        String name = raw.trim().toUpperCase(Locale.ROOT).replace("MINECRAFT:", "").replace(' ', '_');
        if (name.isEmpty() || !name.matches("[A-Z0-9_*]+")) {
            p.sendMessage(txt("§c[Wonder Utils] Nome inválido: " + raw));
            return;
        }
        if (matchFirst(name) == null) {
            p.sendMessage(txt("§c[Wonder Utils] Nenhum item se chama " + name + "."));
            return;
        }
        List<String> now = new ArrayList<>(config().getStringList(v.option.path()));
        for (String e : now) {
            if (e.equalsIgnoreCase(name)) {
                p.sendMessage(txt("§e[Wonder Utils] " + name + " já está na lista."));
                return;
            }
        }
        now.add(name);
        setValue(v, v.option.path(), now, "colocou " + name + " na lista de itens valiosos");
        p.sendMessage(txt("§a[Wonder Utils] " + name + " entrou na lista."));
    }

    // ------------------------------------------------------------------ changing values

    private void setValue(View v, String path, Object value, String log) {
        Map<String, Object> one = new HashMap<>();
        one.put(path, value);
        plugin.setOptions(one, v.player, log);
    }

    /** First click arms the button (it turns red), the second one within 3 seconds confirms. */
    private boolean arm(View v, String key) {
        if (key.equals(v.armed)) return true;
        v.armed = key;
        show(v, false);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (key.equals(v.armed)) {
                v.armed = null;
                if (open.get(v.player.getUniqueId()) == v) show(v, false);
            }
        }, 60L);
        return false;
    }

    private void prompt(View v, String question, Consumer<String> onText) {
        Player p = v.player;
        prompts.put(p.getUniqueId(), new Prompt(v, onText, System.currentTimeMillis() + 120_000));
        p.closeInventory();
        p.sendMessage(txt("§6[Wonder Utils] §f" + question));
        p.sendMessage(txt("§7Mande no chat. Para desistir, escreva §ccancelar§7."));
    }

    private Configuration config() {
        return plugin.getConfig();
    }

    private Object defaultOf(String path) {
        Configuration defs = plugin.getConfig().getDefaults();
        return defs == null ? null : defs.get(path);
    }

    // ------------------------------------------------------------------ events

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof View v)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || p != v.player) return;
        if (!isAdmin(p)) {
            Bukkit.getScheduler().runTask(plugin, () -> p.closeInventory());
            return;
        }
        int raw = e.getRawSlot();
        int topSize = e.getView().getTopInventory().getSize();
        Runnable action = null;
        if (raw >= 0 && raw < topSize) {
            action = v.actions.get(raw);
        } else if (raw >= topSize && v.page == Page.LIST) {
            ItemStack clicked = e.getCurrentItem();
            if (clicked != null && !clicked.getType().isAir()) {
                String name = clicked.getType().name();
                action = () -> addToList(v, name);
            }
        }
        if (action == null) return;
        p.playSound(p, Sound.UI_BUTTON_CLICK, 0.4f, 1.0f);
        // Screens can't be opened or swapped from inside a click event: run it on the next tick.
        Runnable run = action;
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.isOnline() && isAdmin(p)) run.run();
        });
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof View) e.setCancelled(true);
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (e.getInventory().getHolder() instanceof View v) open.remove(v.player.getUniqueId(), v);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        prompts.remove(id);
        open.remove(id);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent e) {
        Prompt pr = prompts.remove(e.getPlayer().getUniqueId());
        if (pr == null || System.currentTimeMillis() > pr.until()) return;
        e.setCancelled(true);
        String text = PlainTextComponentSerializer.plainText().serialize(e.message()).trim();
        Bukkit.getScheduler().runTask(plugin, () -> {
            Player p = pr.view().player;
            if (!p.isOnline() || !isAdmin(p)) return;
            if (text.isEmpty() || text.equalsIgnoreCase("cancelar")) {
                p.sendMessage(txt("§7[Wonder Utils] Cancelado."));
            } else {
                pr.onText().accept(text);
            }
            show(pr.view(), true);
        });
    }

    // ------------------------------------------------------------------ helpers

    private static ItemStack icon(Material m, String name, List<String> lore, boolean glint) {
        ItemStack it = new ItemStack(m != null && m.isItem() ? m : Material.PAPER);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(txt(name));
        if (!lore.isEmpty()) meta.lore(lore.stream().map(PanelModule::txt).toList());
        if (glint) meta.setEnchantmentGlintOverride(true);
        meta.addItemFlags(ItemFlag.values());
        it.setItemMeta(meta);
        return it;
    }

    private static Component txt(String legacy) {
        return LegacyComponentSerializer.legacySection().deserialize(legacy).decoration(TextDecoration.ITALIC, false);
    }

    private static String colorize(String withAmpersands) {
        return withAmpersands.replace('&', '§');
    }

    private static double asDouble(Object o) {
        return o instanceof Number n ? n.doubleValue() : 0;
    }

    static String fmt(double d) {
        if (d == Math.rint(d)) return String.valueOf((long) d);
        return String.valueOf(Math.round(d * 100) / 100.0).replace('.', ',');
    }

    /** The item shown for a list entry: the item itself, or the first item a wildcard matches. */
    private static Material iconFor(String entry) {
        Material m = matchFirst(entry.toUpperCase(Locale.ROOT));
        return m == null ? Material.PAPER : m;
    }

    private static Material matchFirst(String name) {
        if (!name.contains("*")) {
            Material m = Material.getMaterial(name);
            return m != null && m.isItem() ? m : null;
        }
        Pattern p = Pattern.compile(Pattern.quote(name).replace("*", "\\E.*\\Q"));
        for (Material m : Material.values()) {
            if (m.isItem() && !m.isLegacy() && p.matcher(m.name()).matches()) return m;
        }
        return null;
    }
}
