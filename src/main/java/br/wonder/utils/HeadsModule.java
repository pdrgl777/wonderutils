package br.wonder.utils;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import io.papermc.paper.event.player.AsyncChatEvent;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * Head library: a blank head (crafted from paper, leather and brown dye) opens a menu of decorative
 * heads when used in the air. Picking one turns the head in your hand into it. The heads come from
 * the HeadDB plugin; searches in Portuguese are translated to English first.
 *
 * The menu is display only: every click and drag on it is cancelled, the items in it carry a mark,
 * and anything with that mark found outside the menu is deleted.
 */
final class HeadsModule implements Listener {

    /** Profile name of the heads this plugin makes; it stays on the head after placing and breaking. */
    static final String PROFILE_NAME = "WonderUtils";
    private static final int PER_PAGE = 45;
    private static final int SEARCH_LIMIT = 270;

    private enum Mode { CATEGORIES, CATEGORY, SEARCH, RECENT }

    private final class View implements InventoryHolder {
        final Player player;
        final EquipmentSlot hand;
        final int slot;
        Mode mode = Mode.CATEGORIES;
        String categoryId;
        String title = "";
        /** Search results or resolved recents; null while recents still have to be looked up. */
        List<HeadLibrary.Head> found = List.of();
        List<String> recentIds = List.of();
        int page;
        /** Bumped by every new load and by closing the menu: an older load that finishes late is dropped. */
        int generation;
        Inventory inventory;
        final Map<Integer, Consumer<ClickType>> actions = new HashMap<>();

        View(Player player, EquipmentSlot hand, int slot) {
            this.player = player;
            this.hand = hand;
            this.slot = slot;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private final Plugin plugin;
    private final Translator translator;
    private final NamespacedKey recipeKey, ourKey, displayKey, recentKey;
    private final Map<UUID, View> searching = new ConcurrentHashMap<>();
    private final Map<UUID, Long> searchUntil = new ConcurrentHashMap<>();
    private final java.util.Set<UUID> opening = ConcurrentHashMap.newKeySet();
    private BukkitTask warmTask;
    private boolean enabled = true;
    private boolean recipeOn = true;
    private int perCraft = 2;
    private int maxRecent = 18;
    private boolean warnedLinkage;

    HeadsModule(Plugin plugin) {
        this.plugin = plugin;
        this.translator = new Translator(plugin);
        this.recipeKey = new NamespacedKey(plugin, "cabeca_em_branco");
        this.ourKey = new NamespacedKey(plugin, "cabeca");
        this.displayKey = new NamespacedKey(plugin, "vitrine");
        this.recentKey = new NamespacedKey(plugin, "cabecas_recentes");
    }

    void configure(boolean enabled, boolean recipe, int perCraft, int maxRecent, boolean translate, String email,
                   String deeplKey) {
        boolean recipeChanged = this.perCraft != perCraft || this.recipeOn != (enabled && recipe)
            || Bukkit.getRecipe(recipeKey) == null;
        this.enabled = enabled;
        this.recipeOn = enabled && recipe;
        this.perCraft = perCraft;
        this.maxRecent = maxRecent;
        translator.configure(translate, email, deeplKey);
        if (recipeChanged) updateRecipe();
        if (!enabled) closeAll();
        if (warmTask == null) {
            // every 30 s, only does something while the cache is empty (startup, HeadDB reloaded)
            warmTask = Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, () -> {
                try {
                    warmUp();
                } catch (RuntimeException ex) {
                    plugin.getLogger().log(Level.FINE, "Pré-carregamento das cabeças falhou", ex);
                }
            }, 100L, 600L);
        }
    }

    void stop() {
        if (warmTask != null) warmTask.cancel();
        warmTask = null;
        closeAll();
        Bukkit.removeRecipe(recipeKey, false);
    }

    // ------------------------------------------------------------------ recipe and items

    private void updateRecipe() {
        Bukkit.removeRecipe(recipeKey, false);
        if (recipeOn) {
            ShapedRecipe r = new ShapedRecipe(recipeKey, blankHead(perCraft));
            r.shape("DLD", "LPL", "DLD");
            r.setIngredient('D', Material.BROWN_DYE);
            r.setIngredient('L', Material.LEATHER);
            r.setIngredient('P', Material.PAPER);
            Bukkit.addRecipe(r, true);
            for (Player p : Bukkit.getOnlinePlayers()) p.discoverRecipe(recipeKey);
        } else {
            Bukkit.updateRecipes();
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (recipeOn) e.getPlayer().discoverRecipe(recipeKey);
        sweep(e.getPlayer());
    }

    ItemStack blankHead(int amount) {
        ItemStack it = new ItemStack(Material.PLAYER_HEAD, Math.max(1, amount));
        ItemMeta meta = it.getItemMeta();
        meta.customName(txt("§fCabeça em branco"));
        meta.lore(List.of(txt("§7Botão direito no ar pra"), txt("§7escolher qual cabeça ela vira.")));
        meta.getPersistentDataContainer().set(ourKey, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(meta);
        return it;
    }

    /** A head made from the library: same texture = same profile id, so equal heads stack. */
    private ItemStack headItem(HeadLibrary.Head h, int amount) {
        ItemStack it = new ItemStack(Material.PLAYER_HEAD, amount);
        SkullMeta meta = (SkullMeta) it.getItemMeta();
        UUID id = UUID.nameUUIDFromBytes(("wonderutils-head:" + h.texture()).getBytes(StandardCharsets.UTF_8));
        PlayerProfile profile = Bukkit.createProfileExact(id, PROFILE_NAME);
        profile.setProperty(new ProfileProperty("textures", textureValue(h.texture())));
        meta.setPlayerProfile(profile);
        meta.customName(txt("§e" + h.name()));
        meta.getPersistentDataContainer().set(ourKey, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(meta);
        return it;
    }

    private static String textureValue(String hash) {
        String json = "{\"textures\":{\"SKIN\":{\"url\":\"http://textures.minecraft.net/texture/" + hash + "\"}}}";
        return Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Heads that can be changed: the blank one and the ones made here (also after being placed and
     * broken, when the mark is gone but the profile name stays), plus plain heads with no skin.
     * Real player heads and heads from other plugins are left alone.
     */
    boolean isChangeable(ItemStack it) {
        if (it == null || it.getType() != Material.PLAYER_HEAD) return false;
        if (!it.hasItemMeta()) return true;
        if (isDisplay(it)) return false;
        ItemMeta meta = it.getItemMeta();
        if (meta.getPersistentDataContainer().has(ourKey)) return true;
        PlayerProfile profile = ((SkullMeta) meta).getPlayerProfile();
        return profile == null || PROFILE_NAME.equalsIgnoreCase(profile.getName());
    }

    private boolean isDisplay(ItemStack it) {
        return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(displayKey);
    }

    // ------------------------------------------------------------------ opening

    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent e) {
        if (!enabled || e.getAction() != Action.RIGHT_CLICK_AIR) return;
        if (e.useItemInHand() == Event.Result.DENY) return;
        Player p = e.getPlayer();
        PlayerInventory inv = p.getInventory();
        if (e.getHand() == EquipmentSlot.HAND) {
            if (!isChangeable(inv.getItemInMainHand())) return;
        } else if (e.getHand() == EquipmentSlot.OFF_HAND) {
            if (isChangeable(inv.getItemInMainHand()) || !isChangeable(inv.getItemInOffHand())) return;
        } else {
            return;
        }
        e.setUseItemInHand(Event.Result.DENY);
        e.setCancelled(true);
        if (!opening.add(p.getUniqueId())) return; // still opening from the last click
        View v = new View(p, e.getHand(), inv.getHeldItemSlot());
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!p.isOnline()) {
                opening.remove(p.getUniqueId());
                return;
            }
            p.updateInventory(); // undo any head the client already put on the helmet slot
            show(v);
        });
    }

    /** The library without any message; null when HeadDB isn't there or can't be reached. */
    private HeadLibrary rawLibrary() {
        if (!Bukkit.getPluginManager().isPluginEnabled("HeadDB")) return null;
        try {
            return HeadDbLibrary.create();
        } catch (LinkageError err) {
            if (!warnedLinkage) {
                warnedLinkage = true;
                plugin.getLogger().warning("Não deu pra usar a API do HeadDB (" + err + "). Confere a versão do HeadDB.");
            }
            return null;
        }
    }

    /** The library, or null after telling the player why there isn't one. */
    private HeadLibrary library(Player p) {
        HeadLibrary lib = rawLibrary();
        if (lib == null) {
            p.sendMessage(txt("§c[Wonder Utils] A biblioteca de cabeças precisa do plugin HeadDB no servidor."));
            return null;
        }
        String problem = lib.problem();
        if (problem != null) {
            p.sendMessage(txt("§e[Wonder Utils] " + problem));
            return null;
        }
        return lib;
    }

    // ------------------------------------------------------------------ loading (off the main thread)

    private record CatInfo(HeadLibrary.Category category, HeadLibrary.Head icon, int total) {}

    private record Cached(HeadLibrary.Page page, long time) {}

    /** What one page of the menu shows. {@code all} is the whole list when it was worked out here. */
    private record Loaded(List<CatInfo> cats, List<HeadLibrary.Head> heads, int total, List<HeadLibrary.Head> all) {}

    private static final long CACHE_MS = 30 * 60_000L;
    private volatile Object cacheVersion;
    private volatile List<CatInfo> catCache;
    private volatile long catTime;
    private final Map<String, Cached> pageCache = new ConcurrentHashMap<>();

    /** Each HeadDB query goes through every head in the database, so none of it runs on the main thread. */
    private <T> CompletableFuture<T> async(Supplier<T> work) {
        return CompletableFuture.supplyAsync(work, r -> Bukkit.getScheduler().runTaskAsynchronously(plugin, r));
    }

    /** Fills the cache in the background, so even the first menu of the day opens quickly. */
    private void warmUp() {
        if (!enabled || catCache != null) return;
        HeadLibrary lib = rawLibrary();
        if (lib == null || lib.problem() != null) return;
        sync(lib);
        categories(lib);
    }

    /** HeadDB reloaded its database: forget everything. */
    private void sync(HeadLibrary lib) {
        Object version = lib.version();
        if (Objects.equals(version, cacheVersion)) return;
        cacheVersion = version;
        catCache = null;
        pageCache.clear();
    }

    private List<CatInfo> categories(HeadLibrary lib) {
        List<CatInfo> cached = catCache;
        if (cached != null && System.currentTimeMillis() - catTime < CACHE_MS) return cached;
        List<CatInfo> out = new ArrayList<>();
        for (HeadLibrary.Category c : lib.categories()) {
            // the first page of each category is cached here too, so opening one is instant
            HeadLibrary.Page first = categoryPage(lib, c.id(), 0);
            out.add(new CatInfo(c, first.heads().isEmpty() ? null : first.heads().get(0), first.total()));
        }
        catCache = List.copyOf(out);
        catTime = System.currentTimeMillis();
        return catCache;
    }

    private HeadLibrary.Page categoryPage(HeadLibrary lib, String categoryId, int page) {
        String key = categoryId + ":" + page;
        Cached c = pageCache.get(key);
        long now = System.currentTimeMillis();
        if (c != null && now - c.time() < CACHE_MS) return c.page();
        HeadLibrary.Page result = lib.category(categoryId, page * PER_PAGE, PER_PAGE);
        if (pageCache.size() > 300) pageCache.clear();
        pageCache.put(key, new Cached(result, now));
        return result;
    }

    private Loaded fetch(HeadLibrary lib, Mode mode, String categoryId, int page, List<HeadLibrary.Head> found,
                         List<String> recentIds) {
        sync(lib);
        return switch (mode) {
            case CATEGORIES -> {
                List<CatInfo> all = categories(lib);
                yield new Loaded(page(all, page), List.of(), all.size(), null);
            }
            case CATEGORY -> {
                HeadLibrary.Page r = categoryPage(lib, categoryId, page);
                yield new Loaded(List.of(), r.heads(), r.total(), null);
            }
            case RECENT, SEARCH -> {
                List<HeadLibrary.Head> all = found != null ? found : resolve(lib, recentIds);
                yield new Loaded(List.of(), page(all, page), all.size(), all);
            }
        };
    }

    private static List<HeadLibrary.Head> resolve(HeadLibrary lib, List<String> ids) {
        List<HeadLibrary.Head> out = new ArrayList<>();
        if (ids != null) for (String id : ids) {
            HeadLibrary.Head h = lib.find(id);
            if (h != null) out.add(h);
        }
        return out;
    }

    // ------------------------------------------------------------------ drawing

    /** Loads the current page of the view in the background, then opens it. */
    private void show(View v) {
        Player p = v.player;
        UUID id = p.getUniqueId();
        HeadLibrary lib = library(p);
        if (lib == null) {
            opening.remove(id);
            p.closeInventory();
            return;
        }
        int gen = ++v.generation;
        Mode mode = v.mode;
        String categoryId = v.categoryId;
        int page = v.page;
        List<HeadLibrary.Head> found = v.found;
        List<String> recentIds = v.recentIds;
        CompletableFuture<Loaded> load = async(() -> fetch(lib, mode, categoryId, page, found, recentIds));
        // only say "loading" when it really takes a moment
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!load.isDone() && v.generation == gen && p.isOnline()) p.sendActionBar(txt("§7Carregando cabeças..."));
        }, 6L);
        load.whenComplete((data, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            opening.remove(id);
            if (v.generation != gen || !p.isOnline() || !enabled) return; // another click came after, or closed
            if (err != null) {
                plugin.getLogger().log(Level.WARNING, "Erro ao carregar cabeças do HeadDB", err);
                p.sendMessage(txt("§c[Wonder Utils] Deu erro ao carregar as cabeças."));
                return;
            }
            render(v, data);
        }));
    }

    private void render(View v, Loaded data) {
        if (data.all() != null) v.found = data.all();
        int pages = Math.max(1, (data.total() + PER_PAGE - 1) / PER_PAGE);
        if (v.page >= pages) {
            v.page = pages - 1;
            show(v);
            return;
        }
        v.actions.clear();
        List<ItemStack> items = new ArrayList<>();
        List<Consumer<ClickType>> acts = new ArrayList<>();
        String title = v.mode == Mode.CATEGORIES ? "Biblioteca de cabeças" : v.title;
        for (CatInfo c : data.cats()) {
            ItemStack icon = c.icon() == null ? new ItemStack(Material.PLAYER_HEAD) : headItem(c.icon(), 1);
            items.add(decorate(icon, "§e" + c.category().name(),
                List.of("§7" + c.total() + " cabeças", "§eClique pra abrir")));
            acts.add(click -> {
                v.mode = Mode.CATEGORY;
                v.categoryId = c.category().id();
                v.title = c.category().name();
                v.page = 0;
                show(v);
            });
        }
        for (HeadLibrary.Head h : data.heads()) {
            items.add(decorate(headItem(h, 1), "§e" + h.name(),
                List.of("§eClique: §7troca todas da mão", "§eBotão direito: §7troca só uma")));
            acts.add(click -> choose(v, h, !click.isRightClick()));
        }
        if (pages > 1) title += " (" + (v.page + 1) + "/" + pages + ")";

        Inventory inv = Bukkit.createInventory(v, 54, txt("§8" + cut(title, 40)));
        v.inventory = inv;
        for (int i = 0; i < items.size(); i++) {
            inv.setItem(i, items.get(i));
            v.actions.put(i, acts.get(i));
        }
        if (items.isEmpty()) {
            inv.setItem(22, decorate(new ItemStack(Material.BARRIER), v.mode == Mode.RECENT
                ? "§7Nenhuma cabeça recente ainda" : "§7Nada encontrado",
                v.mode == Mode.SEARCH ? List.of("§7Tenta outra palavra.") : List.of()));
        }

        ItemStack filler = decorate(new ItemStack(Material.GRAY_STAINED_GLASS_PANE), " ", List.of());
        for (int s = 45; s < 54; s++) inv.setItem(s, filler);
        if (v.page > 0) button(v, 45, Material.ARROW, "§f◀ Página anterior", List.of(), c -> {
            v.page--;
            show(v);
        });
        if (v.page < pages - 1) button(v, 53, Material.ARROW, "§fPróxima página ▶", List.of(), c -> {
            v.page++;
            show(v);
        });
        button(v, 47, Material.BOOKSHELF, "§eCategorias", List.of("§7Todas as categorias."), c -> {
            v.mode = Mode.CATEGORIES;
            v.page = 0;
            show(v);
        });
        button(v, 48, Material.CLOCK, "§eRecentes", List.of("§7As cabeças que você usou por último."), c -> {
            v.mode = Mode.RECENT;
            v.title = "Recentes";
            v.recentIds = recentIds(v.player);
            v.found = null;
            v.page = 0;
            show(v);
        });
        button(v, 49, Material.NAME_TAG, "§ePesquisar", List.of("§7Pizza, livro, flor, tnt...",
            "§7Pode ser em português ou inglês."), c -> askSearch(v));
        button(v, 51, Material.BARRIER, "§cFechar", List.of(), c -> v.player.closeInventory());

        v.player.openInventory(inv);
    }

    private void button(View v, int slot, Material m, String name, List<String> lore, Consumer<ClickType> act) {
        v.inventory.setItem(slot, decorate(new ItemStack(m), name, lore));
        v.actions.put(slot, act);
    }

    /** Menu items: renamed, flags hidden and marked, so a leaked one can be found and deleted. */
    private ItemStack decorate(ItemStack it, String name, List<String> lore) {
        ItemMeta meta = it.getItemMeta();
        meta.customName(txt(name));
        meta.lore(lore.stream().map(HeadsModule::txt).toList());
        meta.addItemFlags(ItemFlag.values());
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.remove(ourKey);
        pdc.set(displayKey, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(meta);
        return it;
    }

    private static <T> List<T> page(List<T> all, int page) {
        int from = Math.min(all.size(), page * PER_PAGE);
        return List.copyOf(all.subList(from, Math.min(all.size(), from + PER_PAGE)));
    }

    // ------------------------------------------------------------------ choosing

    private void choose(View v, HeadLibrary.Head h, boolean all) {
        Player p = v.player;
        PlayerInventory inv = p.getInventory();
        ItemStack held = v.hand == EquipmentSlot.OFF_HAND ? inv.getItemInOffHand() : inv.getItem(v.slot);
        if (!isChangeable(held)) {
            p.sendMessage(txt("§c[Wonder Utils] A cabeça saiu da sua mão."));
            p.closeInventory();
            return;
        }
        int amount = held.getAmount();
        if (all || amount == 1) {
            put(inv, v, headItem(h, amount));
        } else {
            held.setAmount(amount - 1);
            put(inv, v, held);
            for (ItemStack rest : inv.addItem(headItem(h, 1)).values()) {
                p.getWorld().dropItem(p.getLocation(), rest).setOwner(p.getUniqueId());
            }
        }
        addRecent(p, h.id());
        p.playSound(p, Sound.ENTITY_ITEM_PICKUP, 0.5f, 1.2f);
        p.sendActionBar(txt("§aVirou: §e" + h.name()));
        if (all) p.closeInventory();
    }

    private static void put(PlayerInventory inv, View v, ItemStack it) {
        if (v.hand == EquipmentSlot.OFF_HAND) inv.setItemInOffHand(it);
        else inv.setItem(v.slot, it);
    }

    // ------------------------------------------------------------------ recents

    private List<String> recentIds(Player p) {
        String raw = p.getPersistentDataContainer().get(recentKey, PersistentDataType.STRING);
        List<String> out = new ArrayList<>();
        if (raw != null) for (String s : raw.split(",")) if (!s.isBlank()) out.add(s);
        return out;
    }

    private void addRecent(Player p, String id) {
        List<String> ids = recentIds(p);
        ids.remove(id);
        ids.add(0, id);
        while (ids.size() > maxRecent) ids.remove(ids.size() - 1);
        p.getPersistentDataContainer().set(recentKey, PersistentDataType.STRING, String.join(",", ids));
    }

    // ------------------------------------------------------------------ search

    private record Found(String english, List<HeadLibrary.Head> heads) {}

    private void askSearch(View v) {
        Player p = v.player;
        if (isBedrock(p)) {
            p.closeInventory();
            // the form only shows once the chest menu is really closed on the phone
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!p.isOnline() || !enabled) return;
                boolean sent;
                try {
                    sent = BedrockForms.askText(plugin, p, "Pesquisar cabeça", "Qual cabeça você procura?",
                        "pizza, livro, flor, tnt...", text -> {
                            if (!p.isOnline() || !enabled) return;
                            if (text == null || text.isBlank()) show(v);
                            else runSearch(v, text.trim());
                        });
                } catch (LinkageError e) {
                    sent = false;
                }
                if (!sent) askInChat(v);
            }, 10L);
            return;
        }
        askInChat(v);
    }

    /** Only touches the Floodgate classes when Floodgate is there: without it they don't even load. */
    private static boolean isBedrock(Player p) {
        if (!Bukkit.getPluginManager().isPluginEnabled("floodgate")) return false;
        try {
            return BedrockForms.isBedrock(p);
        } catch (LinkageError e) {
            return false;
        }
    }

    private void askInChat(View v) {
        Player p = v.player;
        searching.put(p.getUniqueId(), v);
        searchUntil.put(p.getUniqueId(), System.currentTimeMillis() + 120_000);
        p.closeInventory();
        p.sendMessage(txt("§6[Wonder Utils] §fQual cabeça você procura? §7(pizza, livro, flor, tnt...)"));
        p.sendMessage(txt("§7Escreve no chat. Pra desistir, escreve §ccancelar§7."));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        View v = searching.remove(id);
        Long until = searchUntil.remove(id);
        if (v == null || until == null || System.currentTimeMillis() > until) return;
        e.setCancelled(true);
        String text = PlainTextComponentSerializer.plainText().serialize(e.message()).trim();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!v.player.isOnline() || !enabled) return;
            if (text.isEmpty() || text.equalsIgnoreCase("cancelar")) {
                show(v);
                return;
            }
            runSearch(v, text);
        });
    }

    private void runSearch(View v, String text) {
        {
            HeadLibrary lib = library(v.player);
            if (lib == null) return;
            v.player.sendMessage(txt("§7Procurando §f" + text + "§7..."));
            int gen = ++v.generation;
            String original = Translator.normalize(text);
            translator.toEnglish(text)
                .exceptionally(err -> null)
                .thenCompose(en -> async(() -> new Found(en, search(lib, original, en))))
                .whenComplete((found, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
                    if (v.generation != gen || !v.player.isOnline() || !enabled) return;
                    if (err != null) {
                        plugin.getLogger().log(Level.WARNING, "Erro na pesquisa de cabeças", err);
                        v.player.sendMessage(txt("§c[Wonder Utils] Deu erro na pesquisa."));
                        return;
                    }
                    String en = found.english();
                    v.mode = Mode.SEARCH;
                    v.found = found.heads();
                    v.title = en != null && !en.equals(original) ? original + " (" + en + ")" : original;
                    v.page = 0;
                    show(v);
                }));
        }
    }

    /** Searches the English version and what was typed, English results first, no repeats. */
    private static List<HeadLibrary.Head> search(HeadLibrary lib, String original, String english) {
        Map<String, HeadLibrary.Head> merged = new LinkedHashMap<>();
        List<String> queries = new ArrayList<>();
        if (english != null) queries.add(english);
        if (!queries.contains(original)) queries.add(original);
        for (String q : queries) {
            for (HeadLibrary.Head h : lib.search(q, SEARCH_LIMIT)) merged.putIfAbsent(h.id(), h);
        }
        return List.copyOf(merged.values());
    }

    // ------------------------------------------------------------------ menu protection

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof View v)) return;
        e.setCancelled(true);
        if (e.getWhoClicked() != v.player) return;
        int raw = e.getRawSlot();
        if (raw < 0 || raw >= e.getView().getTopInventory().getSize()) return;
        Consumer<ClickType> act = v.actions.get(raw);
        if (act == null) return;
        ClickType click = e.getClick();
        v.player.playSound(v.player, Sound.UI_BUTTON_CLICK, 0.4f, 1.0f);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (v.player.isOnline() && v.player.getOpenInventory().getTopInventory().getHolder() == v) act.accept(click);
        });
    }

    /** Again at the end, in case another plugin un-cancelled the click. */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onClickLast(InventoryClickEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof View) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof View) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDragLast(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof View) e.setCancelled(true);
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (e.getInventory().getHolder() instanceof View v && e.getPlayer() instanceof Player p) {
            // closed for real (not swapped for the next page): a page still loading must not pop up
            if (e.getReason() != InventoryCloseEvent.Reason.OPEN_NEW) v.generation++;
            Bukkit.getScheduler().runTask(plugin, () -> sweep(p));
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDropDisplay(PlayerDropItemEvent e) {
        if (isDisplay(e.getItemDrop().getItemStack())) e.getItemDrop().remove();
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlaceDisplay(BlockPlaceEvent e) {
        if (!isDisplay(e.getItemInHand())) return;
        e.setCancelled(true);
        Bukkit.getScheduler().runTask(plugin, () -> sweep(e.getPlayer()));
    }

    /** Deletes any menu item that somehow ended up with the player. */
    private void sweep(Player p) {
        if (!p.isOnline()) return;
        PlayerInventory inv = p.getInventory();
        ItemStack[] contents = inv.getContents();
        for (int i = 0; i < contents.length; i++) {
            if (isDisplay(contents[i])) inv.setItem(i, null);
        }
        if (isDisplay(p.getItemOnCursor())) p.setItemOnCursor(null);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        searching.remove(e.getPlayer().getUniqueId());
        searchUntil.remove(e.getPlayer().getUniqueId());
        opening.remove(e.getPlayer().getUniqueId());
    }

    void closeAll() {
        searching.clear();
        searchUntil.clear();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof View) p.closeInventory();
        }
    }

    // ------------------------------------------------------------------ helpers

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }

    private static Component txt(String legacy) {
        return LegacyComponentSerializer.legacySection().deserialize(legacy).decoration(TextDecoration.ITALIC, false);
    }
}
