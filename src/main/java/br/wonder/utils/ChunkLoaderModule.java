package br.wonder.utils;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

/**
 * Chunk loaders: a crafted lodestone that keeps its chunk loaded. One per chunk, a limit per
 * player. Only the owner (and OPs) get it back when it breaks; anyone else breaks it for nothing.
 * /loaders lists your own (OPs see everyone's) and finds them.
 */
final class ChunkLoaderModule implements Listener, TabExecutor {

    static final class Loader {
        final UUID id;
        UUID owner;
        String ownerName;
        AlarmStore.Pos pos;
        long created;

        Loader(UUID id) {
            this.id = id;
        }

        int chunkX() {
            return pos.x() >> 4;
        }

        int chunkZ() {
            return pos.z() >> 4;
        }
    }

    private record ChunkId(UUID world, int x, int z) {}

    private final Plugin plugin;
    private final Locator locator;
    private final File file;
    private final NamespacedKey itemKey, recipeKey;
    private final Map<UUID, Loader> byId = new LinkedHashMap<>();
    private final Map<AlarmStore.Pos, Loader> byPos = new HashMap<>();
    private final Map<ChunkId, Loader> byChunk = new HashMap<>();
    private boolean enabled, started;
    private int limit = 2;

    ChunkLoaderModule(Plugin plugin, Locator locator) {
        this.plugin = plugin;
        this.locator = locator;
        this.file = new File(plugin.getDataFolder(), "carregadores.yml");
        this.itemKey = new NamespacedKey(plugin, "carregador_de_chunk");
        this.recipeKey = new NamespacedKey(plugin, "carregador_de_chunk");
        load();
    }

    void configure(boolean enabled, int limit) {
        boolean was = this.enabled;
        this.enabled = enabled;
        this.limit = limit;
        if (enabled == was && started) return;
        started = true;
        Bukkit.removeRecipe(recipeKey, false);
        if (enabled) {
            ShapedRecipe r = new ShapedRecipe(recipeKey, item());
            r.shape(" N ", "BLB", " B ");
            r.setIngredient('N', Material.NETHER_STAR);
            r.setIngredient('L', Material.LODESTONE);
            r.setIngredient('B', Material.REDSTONE_BLOCK);
            Bukkit.addRecipe(r, true);
            for (Player p : Bukkit.getOnlinePlayers()) p.discoverRecipe(recipeKey);
            Bukkit.getScheduler().runTask(plugin, () -> {
                for (World w : Bukkit.getWorlds()) ticketsFor(w);
            });
        } else {
            Bukkit.updateRecipes();
            Bukkit.getWorlds().forEach(w -> w.removePluginChunkTickets(plugin));
        }
    }

    void stop() {
        Bukkit.removeRecipe(recipeKey, false);
        for (World w : Bukkit.getWorlds()) w.removePluginChunkTickets(plugin);
        closeMenus();
        save();
    }

    /** Keeps every loader's chunk loaded, and forgets the ones whose block is gone. */
    private void ticketsFor(World w) {
        if (!enabled) return;
        for (Loader l : List.copyOf(byId.values())) {
            if (!l.pos.world().equals(w.getUID())) continue;
            w.addPluginChunkTicket(l.chunkX(), l.chunkZ(), plugin);
            if (w.getBlockAt(l.pos.x(), l.pos.y(), l.pos.z()).getType() != Material.LODESTONE) {
                plugin.getLogger().info("Carregador de " + l.ownerName + " sumiu do mundo em " + l.pos.x() + " " + l.pos.y()
                    + " " + l.pos.z() + "; removido.");
                forget(l);
            }
        }
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent e) {
        ticketsFor(e.getWorld());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (enabled) e.getPlayer().discoverRecipe(recipeKey);
    }

    // ------------------------------------------------------------------ item

    ItemStack item() {
        ItemStack it = new ItemStack(Material.LODESTONE);
        ItemMeta meta = it.getItemMeta();
        meta.itemName(txt("§bCarregador de Chunk"));
        meta.lore(List.of(
            txt("§7Mantém a chunk onde ele está"),
            txt("§7sempre carregada."),
            txt("§7Só um por chunk. §f/loaders")));
        meta.setEnchantmentGlintOverride(true);
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(meta);
        return it;
    }

    boolean isLoader(ItemStack it) {
        return it != null && it.getType() == Material.LODESTONE && it.hasItemMeta()
            && it.getItemMeta().getPersistentDataContainer().has(itemKey);
    }

    /** A loader can't be the lodestone of another loader (or of anything else). */
    @EventHandler
    public void onPrepareCraft(PrepareItemCraftEvent e) {
        Recipe r = e.getRecipe();
        if (r == null) return;
        for (ItemStack it : e.getInventory().getMatrix()) {
            if (isLoader(it)) {
                e.getInventory().setResult(null);
                return;
            }
        }
    }

    // ------------------------------------------------------------------ placing and breaking

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlaceCheck(BlockPlaceEvent e) {
        if (!isLoader(e.getItemInHand())) return;
        Player p = e.getPlayer();
        if (!enabled) {
            e.setCancelled(true);
            p.sendActionBar(txt("§cOs carregadores de chunk estão desligados no servidor."));
            return;
        }
        Block b = e.getBlockPlaced();
        Loader there = byChunk.get(new ChunkId(b.getWorld().getUID(), b.getX() >> 4, b.getZ() >> 4));
        if (there != null) {
            e.setCancelled(true);
            String whose = there.owner.equals(p.getUniqueId()) ? "um seu" : "um de " + there.ownerName;
            p.sendActionBar(txt("§cEssa chunk já tem um carregador (" + whose + ")."));
            return;
        }
        int mine = ownedBy(p.getUniqueId()).size();
        if (mine >= limit) {
            e.setCancelled(true);
            p.sendActionBar(txt("§cVocê já tem " + mine + " carregadores (o limite é " + limit + ")."));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (!enabled || !isLoader(e.getItemInHand())) return;
        Player p = e.getPlayer();
        Block b = e.getBlockPlaced();
        Loader l = new Loader(UUID.randomUUID());
        l.owner = p.getUniqueId();
        l.ownerName = p.getName();
        l.pos = AlarmStore.Pos.of(b);
        l.created = System.currentTimeMillis();
        remember(l);
        b.getWorld().addPluginChunkTicket(l.chunkX(), l.chunkZ(), plugin);
        save();
        p.sendMessage(txt("§b[Carregador] §fEssa chunk agora fica sempre carregada. §7("
            + ownedBy(p.getUniqueId()).size() + " de " + limit + ")"));
        p.playSound(b.getLocation(), Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.8f, 1.2f);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Loader l = byPos.get(AlarmStore.Pos.of(e.getBlock()));
        if (l == null) return;
        Player p = e.getPlayer();
        boolean rights = l.owner.equals(p.getUniqueId()) || PanelModule.isAdmin(p);
        e.setDropItems(false);
        e.setExpToDrop(0);
        forget(l);
        save();
        if (rights) {
            if (p.getGameMode() != GameMode.CREATIVE) {
                e.getBlock().getWorld().dropItemNaturally(e.getBlock().getLocation().add(0.5, 0.5, 0.5), item());
            }
            p.sendActionBar(txt("§bCarregador de chunk retirado."));
        } else {
            p.sendActionBar(txt("§cEsse carregador era de " + l.ownerName + ". Ele se perdeu."));
            Player owner = Bukkit.getPlayer(l.owner);
            if (owner != null) {
                owner.sendMessage(txt("§c[Carregador] " + p.getName() + " quebrou seu carregador em §e" + l.pos.x() + " "
                    + l.pos.y() + " " + l.pos.z() + "§c."));
                owner.playSound(owner, Sound.BLOCK_BELL_USE, 1f, 1f);
            }
        }
    }

    private void remember(Loader l) {
        byId.put(l.id, l);
        byPos.put(l.pos, l);
        byChunk.put(new ChunkId(l.pos.world(), l.chunkX(), l.chunkZ()), l);
    }

    private void forget(Loader l) {
        byId.remove(l.id);
        byPos.remove(l.pos, l);
        byChunk.remove(new ChunkId(l.pos.world(), l.chunkX(), l.chunkZ()), l);
        World w = Bukkit.getWorld(l.pos.world());
        if (w != null) w.removePluginChunkTicket(l.chunkX(), l.chunkZ(), plugin);
    }

    private List<Loader> ownedBy(UUID owner) {
        List<Loader> out = new ArrayList<>();
        for (Loader l : byId.values()) if (l.owner.equals(owner)) out.add(l);
        return out;
    }

    // ------------------------------------------------------------------ protection

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) {
        if (!byPos.isEmpty()) e.blockList().removeIf(b -> byPos.containsKey(AlarmStore.Pos.of(b)));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        if (!byPos.isEmpty()) e.blockList().removeIf(b -> byPos.containsKey(AlarmStore.Pos.of(b)));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent e) {
        for (Block b : e.getBlocks()) {
            if (byPos.containsKey(AlarmStore.Pos.of(b))) {
                e.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent e) {
        for (Block b : e.getBlocks()) {
            if (byPos.containsKey(AlarmStore.Pos.of(b))) {
                e.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityChange(EntityChangeBlockEvent e) {
        if (byPos.containsKey(AlarmStore.Pos.of(e.getBlock()))) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ /loaders

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage("Carregadores: " + byId.size());
            for (Loader l : byId.values()) {
                World w = Bukkit.getWorld(l.pos.world());
                sender.sendMessage("- " + l.ownerName + ": " + (w == null ? "?" : w.getName()) + " " + l.pos.x() + " " + l.pos.y() + " " + l.pos.z());
            }
            return true;
        }
        Menu m = new Menu(p, PanelModule.isAdmin(p));
        render(m);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        return List.of();
    }

    private final class Menu implements InventoryHolder {
        final Player player;
        final boolean all;
        int page;
        Inventory inventory;
        final Map<Integer, Runnable> actions = new HashMap<>();

        Menu(Player player, boolean all) {
            this.player = player;
            this.all = all;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private void render(Menu m) {
        m.actions.clear();
        List<Loader> list = m.all ? new ArrayList<>(byId.values()) : ownedBy(m.player.getUniqueId());
        list.sort(Comparator.comparing((Loader l) -> l.ownerName.toLowerCase()).thenComparingLong(l -> l.created));
        int pages = Math.max(1, (list.size() + 44) / 45);
        m.page = Math.max(0, Math.min(m.page, pages - 1));
        String title = m.all ? "Carregadores (todos)" : "Seus carregadores";
        m.inventory = Bukkit.createInventory(m, 54, txt("§8" + title + (pages > 1 ? " " + (m.page + 1) + "/" + pages : "")));
        for (int i = 0; i < 45; i++) {
            int idx = m.page * 45 + i;
            if (idx >= list.size()) break;
            Loader l = list.get(idx);
            World w = Bukkit.getWorld(l.pos.world());
            List<String> lore = new ArrayList<>();
            if (m.all) lore.add("§7Dono: §f" + l.ownerName);
            lore.add("§7" + dimension(w));
            lore.add("§7X §f" + l.pos.x() + "  §7Y §f" + l.pos.y() + "  §7Z §f" + l.pos.z());
            lore.add("§7Chunk §f" + l.chunkX() + ", " + l.chunkZ());
            lore.add("");
            lore.add("§eClique pra localizar");
            put(m, i, icon(Material.LODESTONE, "§bCarregador " + (idx + 1), lore), () -> {
                if (!byId.containsKey(l.id)) return;
                if (w == null || !w.equals(m.player.getWorld())) {
                    m.player.sendMessage(txt("§c[Carregador] Ele está em outra dimensão (" + dimension(w) + ")."));
                    return;
                }
                m.player.closeInventory();
                locator.start(m.player, w.getBlockAt(l.pos.x(), l.pos.y(), l.pos.z()), "§bCarregador de chunk",
                    Color.AQUA, () -> byId.containsKey(l.id));
            });
        }
        if (list.isEmpty()) {
            m.inventory.setItem(22, icon(Material.BARRIER, "§7Nenhum carregador", List.of(
                "§7Faça um na mesa de trabalho:", "§7estrela do Nether em cima, magnetita no meio",
                "§7e 3 blocos de redstone em volta.")));
        }
        int mine = ownedBy(m.player.getUniqueId()).size();
        m.inventory.setItem(49, icon(Material.BOOK, "§fVocê tem " + mine + " de " + limit, List.of(
            "§7Um carregador por chunk.", "§7Se outra pessoa quebrar o seu,", "§7ele se perde.")));
        if (m.page > 0) put(m, 45, icon(Material.ARROW, "§fPágina anterior", List.of()), () -> {
            m.page--;
            render(m);
        });
        if (m.page < pages - 1) put(m, 53, icon(Material.ARROW, "§fPróxima página", List.of()), () -> {
            m.page++;
            render(m);
        });
        if (pages == 1) put(m, 53, icon(Material.BARRIER, "§cFechar", List.of()), () -> m.player.closeInventory());
        m.player.openInventory(m.inventory);
    }

    private void put(Menu m, int slot, ItemStack it, Runnable action) {
        m.inventory.setItem(slot, it);
        if (action != null) m.actions.put(slot, action);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onMenuClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Menu m)) return;
        e.setCancelled(true);
        if (e.getWhoClicked() != m.player) return;
        int raw = e.getRawSlot();
        if (raw < 0 || raw >= e.getView().getTopInventory().getSize()) return;
        Runnable act = m.actions.get(raw);
        if (act == null) return;
        m.player.playSound(m.player, Sound.UI_BUTTON_CLICK, 0.4f, 1.0f);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (m.player.isOnline() && m.player.getOpenInventory().getTopInventory().getHolder() == m) act.run();
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onMenuClickLast(InventoryClickEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Menu) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onMenuDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Menu) e.setCancelled(true);
    }

    private void closeMenus() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof Menu) p.closeInventory();
        }
    }

    private static ItemStack icon(Material mat, String name, List<String> lore) {
        ItemStack it = new ItemStack(mat);
        ItemMeta meta = it.getItemMeta();
        meta.customName(txt(name));
        meta.lore(lore.stream().map(ChunkLoaderModule::txt).toList());
        meta.addItemFlags(ItemFlag.values());
        it.setItemMeta(meta);
        return it;
    }

    private static String dimension(World w) {
        if (w == null) return "Mundo que não existe mais";
        return switch (w.getEnvironment()) {
            case NETHER -> "Nether";
            case THE_END -> "Fim";
            case NORMAL -> "Mundo normal";
            default -> w.getName();
        };
    }

    // ------------------------------------------------------------------ file

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Loader l : byId.values()) {
            String p = "carregadores." + l.id + ".";
            y.set(p + "dono", l.owner.toString());
            y.set(p + "nome-do-dono", l.ownerName);
            y.set(p + "mundo", l.pos.world().toString());
            y.set(p + "x", l.pos.x());
            y.set(p + "y", l.pos.y());
            y.set(p + "z", l.pos.z());
            y.set(p + "criado", l.created);
        }
        try {
            y.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Não deu pra salvar carregadores.yml: " + e.getMessage());
        }
    }

    private void load() {
        if (!file.isFile()) return;
        ConfigurationSection all = YamlConfiguration.loadConfiguration(file).getConfigurationSection("carregadores");
        if (all == null) return;
        for (Iterator<String> it = all.getKeys(false).iterator(); it.hasNext(); ) {
            String k = it.next();
            ConfigurationSection s = all.getConfigurationSection(k);
            try {
                Loader l = new Loader(UUID.fromString(k));
                l.owner = UUID.fromString(s.getString("dono"));
                l.ownerName = s.getString("nome-do-dono", "?");
                l.pos = new AlarmStore.Pos(UUID.fromString(s.getString("mundo")), s.getInt("x"), s.getInt("y"), s.getInt("z"));
                l.created = s.getLong("criado");
                remember(l);
            } catch (RuntimeException e) {
                plugin.getLogger().warning("Carregador com erro em carregadores.yml (" + k + "): " + e.getMessage());
            }
        }
    }

    private static Component txt(String legacy) {
        return LegacyComponentSerializer.legacySection().deserialize(legacy).decoration(TextDecoration.ITALIC, false);
    }
}
