package br.wonder.utils;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.DyeColor;
import org.bukkit.GameMode;
import org.bukkit.Keyed;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;
import org.bukkit.inventory.SmokingRecipe;
import org.bukkit.inventory.StonecuttingRecipe;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionType;

/**
 * Extra recipes: a lot more on the stonecutter (wood, stone, copper, recycling, gravel), grass from
 * dirt and seeds, leather from rotten flesh in the smoker, and invisible item frames, which show up
 * again while they're empty so nobody loses one on a wall.
 */
final class ExtraRecipesModule implements Listener {

    record Options(boolean wood, boolean stone, boolean copper, boolean recycle, boolean gravel, boolean wool,
                   boolean grass, boolean leather, boolean frames, boolean string, boolean wart, boolean ice,
                   boolean flint, boolean backToBlocks) {
        static final Options NONE = new Options(false, false, false, false, false, false, false, false, false,
            false, false, false, false, false);
    }

    private static final String[] WOODS = {"OAK", "SPRUCE", "BIRCH", "JUNGLE", "ACACIA", "DARK_OAK", "MANGROVE",
        "CHERRY", "PALE_OAK", "CRIMSON", "WARPED"};
    private static final String[] OXIDATION = {"", "EXPOSED_", "WEATHERED_", "OXIDIZED_"};

    private final Plugin plugin;
    private final NamespacedKey frameKey, frameRecipe, glowFrameRecipe, grassRecipe, leatherRecipe;
    private final List<NamespacedKey> registered = new ArrayList<>();
    /** Crafting-table recipes, shown in everyone's recipe book. */
    private final List<NamespacedKey> book = new ArrayList<>();
    private Options current;
    private Set<String> vanillaCuts;

    ExtraRecipesModule(Plugin plugin) {
        this.plugin = plugin;
        this.frameKey = new NamespacedKey(plugin, "moldura_invisivel");
        this.frameRecipe = new NamespacedKey(plugin, "moldura_invisivel");
        this.glowFrameRecipe = new NamespacedKey(plugin, "moldura_brilhante_invisivel");
        this.grassRecipe = new NamespacedKey(plugin, "grama_com_semente");
        this.leatherRecipe = new NamespacedKey(plugin, "couro_de_carne_podre");
    }

    void configure(boolean enabled, Options o) {
        Options next = enabled ? o : Options.NONE;
        if (next.equals(current)) return;
        current = next;
        for (NamespacedKey k : registered) Bukkit.removeRecipe(k);
        registered.clear();
        book.clear();
        if (vanillaCuts == null) vanillaCuts = vanillaCuts();

        Map<String, Recipe> recipes = new LinkedHashMap<>();
        if (next.wood()) wood(recipes);
        if (next.stone()) stone(recipes);
        if (next.copper()) copper(recipes);
        if (next.recycle()) recycle(recipes);
        if (next.gravel()) {
            cut(recipes, "STONE", "GRAVEL", 1);
            cut(recipes, "COBBLESTONE", "GRAVEL", 1);
            cut(recipes, "GRAVEL", "FLINT", 1);
        }
        if (next.wool()) wool(recipes);
        if (next.string()) {
            ShapelessRecipe r = new ShapelessRecipe(key("linha_de_la"), new ItemStack(Material.STRING, 4));
            r.addIngredient(new RecipeChoice.MaterialChoice(Tag.WOOL));
            recipes.put("linha_de_la", r);
        }
        if (next.wart()) unpack(recipes, "verruga_do_nether", Material.NETHER_WART_BLOCK, Material.NETHER_WART);
        if (next.ice()) {
            unpack(recipes, "gelo_compactado_de_gelo_azul", Material.BLUE_ICE, Material.PACKED_ICE);
            unpack(recipes, "gelo_de_gelo_compactado", Material.PACKED_ICE, Material.ICE);
        }
        if (next.flint()) {
            ShapedRecipe r = new ShapedRecipe(key("cascalho_de_silex"), new ItemStack(Material.GRAVEL));
            r.shape("##", "##");
            r.setIngredient('#', Material.FLINT);
            recipes.put("cascalho_de_silex", r);
        }
        if (next.backToBlocks()) backToBlocks(recipes);
        if (next.grass()) {
            ShapelessRecipe r = new ShapelessRecipe(grassRecipe, new ItemStack(Material.GRASS_BLOCK));
            r.addIngredient(Material.DIRT);
            r.addIngredient(Material.WHEAT_SEEDS);
            recipes.put(grassRecipe.getKey(), r);
        }
        if (next.leather()) {
            recipes.put(leatherRecipe.getKey(), new SmokingRecipe(leatherRecipe, new ItemStack(Material.LEATHER),
                Material.ROTTEN_FLESH, 0.1f, 100));
        }
        if (next.frames()) {
            recipes.put(frameRecipe.getKey(), frameRecipe(frameRecipe, Material.ITEM_FRAME));
            recipes.put(glowFrameRecipe.getKey(), frameRecipe(glowFrameRecipe, Material.GLOW_ITEM_FRAME));
        }
        for (Recipe r : recipes.values()) {
            try {
                if (Bukkit.addRecipe(r)) {
                    registered.add(((Keyed) r).getKey());
                    if (!(r instanceof StonecuttingRecipe)) book.add(((Keyed) r).getKey());
                }
            } catch (RuntimeException e) {
                plugin.getLogger().warning("Receita não entrou: " + ((Keyed) r).getKey() + " (" + e.getMessage() + ")");
            }
        }
        Bukkit.updateRecipes();
        for (Player p : Bukkit.getOnlinePlayers()) discover(p);
        plugin.getLogger().info("Receitas extras: " + registered.size());
    }

    void stop() {
        for (NamespacedKey k : registered) Bukkit.removeRecipe(k);
        registered.clear();
        book.clear();
        current = null;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        discover(e.getPlayer());
    }

    private void discover(Player p) {
        if (!book.isEmpty()) p.discoverRecipes(book);
    }

    private NamespacedKey key(String id) {
        return new NamespacedKey(plugin, id);
    }

    // ------------------------------------------------------------------ crafting table

    /** One block back into the 9 it was made of. */
    private void unpack(Map<String, Recipe> recipes, String id, Material block, Material out) {
        ShapelessRecipe r = new ShapelessRecipe(key(id), new ItemStack(out, 9));
        r.addIngredient(block);
        recipes.put(id, r);
    }

    /**
     * Back to blocks: 2 slabs (one over the other) make 1 block and 4 stairs (2x2) make 3, the same
     * as or less than what they cost, so nothing gets duplicated. Slabs the game already turns into
     * something else that way (chiseled blocks, purpur pillar, bamboo mosaic) are left alone.
     */
    private void backToBlocks(Map<String, Recipe> recipes) {
        Set<Material> taken = vanillaVertical();
        for (Material m : Material.values()) {
            if (m.isLegacy() || !m.isItem()) continue;
            String n = m.name();
            boolean slab = n.endsWith("_SLAB"), stairs = n.endsWith("_STAIRS");
            if (!slab && !stairs) continue;
            if (slab && taken.contains(m)) continue;
            Material full = fullBlockOf(n.substring(0, n.length() - (slab ? 5 : 7)));
            if (full == null) continue;
            String id = ("bloco/" + n).toLowerCase(Locale.ROOT);
            ShapedRecipe r = new ShapedRecipe(key(id), new ItemStack(full, slab ? 1 : 3));
            if (slab) r.shape("#", "#");
            else r.shape("##", "##");
            r.setIngredient('#', m);
            r.setGroup(slab ? "de_volta_pra_bloco_lajes" : "de_volta_pra_bloco_escadas");
            recipes.put(id, r);
        }
    }

    private static Material fullBlockOf(String base) {
        for (String c : new String[] {base + "_PLANKS", base, base + "S", base + "_BLOCK"}) {
            Material f = Material.matchMaterial(c);
            if (f != null && !f.isLegacy() && f.isBlock() && f.isSolid() && f.isItem()) return f;
        }
        return null;
    }

    /** Items the game already crafts with 2 of them one over the other. */
    private static Set<Material> vanillaVertical() {
        Set<Material> out = new HashSet<>();
        for (Iterator<Recipe> it = Bukkit.recipeIterator(); it.hasNext(); ) {
            if (!(it.next() instanceof ShapedRecipe r) || !r.getKey().getNamespace().equals("minecraft")) continue;
            String[] shape = r.getShape();
            if (shape.length != 2 || shape[0].length() != 1 || shape[1].length() != 1) continue;
            for (RecipeChoice c : r.getChoiceMap().values()) {
                if (c instanceof RecipeChoice.MaterialChoice mc) out.addAll(mc.getChoices());
            }
        }
        return out;
    }

    /** Woolcutter: wool on the stonecutter gives slabs, stairs, carpets and cushions of its color. */
    private void wool(Map<String, Recipe> recipes) {
        for (DyeColor c : DyeColor.values()) {
            String w = c.name() + "_WOOL";
            cut(recipes, w, w + "_SLAB", 2);
            cut(recipes, w, w + "_STAIRS", 1);
            cut(recipes, w, c.name() + "_CARPET", 2);
            cut(recipes, w, c.name() + "_CUSHION", 1);
        }
    }

    // ------------------------------------------------------------------ stonecutter

    /** Input-output pairs the game already has, so nothing is added twice. */
    private static Set<String> vanillaCuts() {
        Set<String> out = new HashSet<>();
        for (Iterator<Recipe> it = Bukkit.recipeIterator(); it.hasNext(); ) {
            if (!(it.next() instanceof StonecuttingRecipe r) || !r.getKey().getNamespace().equals("minecraft")) continue;
            if (r.getInputChoice() instanceof RecipeChoice.MaterialChoice mc) {
                for (Material m : mc.getChoices()) out.add(m.name() + ">" + r.getResult().getType().name());
            }
        }
        return out;
    }

    /** Vanilla stonecutter outputs of one block, to give the same ones to another. */
    private static List<ItemStack> vanillaOutputs(Material input) {
        List<ItemStack> out = new ArrayList<>();
        for (Iterator<Recipe> it = Bukkit.recipeIterator(); it.hasNext(); ) {
            if (!(it.next() instanceof StonecuttingRecipe r) || !r.getKey().getNamespace().equals("minecraft")) continue;
            if (r.getInputChoice() instanceof RecipeChoice.MaterialChoice mc && mc.getChoices().contains(input)) {
                out.add(r.getResult());
            }
        }
        return out;
    }

    private void cut(Map<String, Recipe> recipes, String in, String out, int amount) {
        Material i = Material.matchMaterial(in), o = Material.matchMaterial(out);
        if (i == null || o == null || i == o || !i.isItem() || !o.isItem()) return;
        if (vanillaCuts.contains(i.name() + ">" + o.name())) return;
        String id = ("corte/" + i.name() + "/" + o.name()).toLowerCase(Locale.ROOT);
        if (recipes.containsKey(id)) return;
        NamespacedKey key = new NamespacedKey(plugin, id);
        recipes.put(id, new StonecuttingRecipe(key, new ItemStack(o, amount), i));
    }

    private void wood(Map<String, Recipe> r) {
        for (String w : WOODS) {
            boolean nether = w.equals("CRIMSON") || w.equals("WARPED");
            String log = nether ? "_STEM" : "_LOG", wood = nether ? "_HYPHAE" : "_WOOD";
            String[][] logs = {{w + log, "STRIPPED_" + w + log}, {w + wood, "STRIPPED_" + w + wood},
                {"STRIPPED_" + w + log, null}, {"STRIPPED_" + w + wood, null}};
            for (String[] l : logs) {
                String in = l[0];
                cut(r, in, w + "_PLANKS", 4);
                cut(r, in, w + "_STAIRS", 4);
                cut(r, in, w + "_SLAB", 8);
                cut(r, in, w + "_FENCE", 4);
                cut(r, in, w + "_FENCE_GATE", 1);
                cut(r, in, w + "_DOOR", 2);
                cut(r, in, w + "_TRAPDOOR", 4);
                cut(r, in, w + "_BUTTON", 4);
                cut(r, in, w + "_PRESSURE_PLATE", 2);
                cut(r, in, w + "_SIGN", 2);
                cut(r, in, w + "_SHELF", 1);
                if (l[1] != null) cut(r, in, l[1], 1);
            }
            planks(r, w + "_PLANKS", w);
        }
        for (String in : new String[] {"BAMBOO_BLOCK", "STRIPPED_BAMBOO_BLOCK"}) {
            cut(r, in, "BAMBOO_PLANKS", 2);
            cut(r, in, "BAMBOO_MOSAIC", 2);
            cut(r, in, "BAMBOO_STAIRS", 2);
            cut(r, in, "BAMBOO_MOSAIC_STAIRS", 2);
            cut(r, in, "BAMBOO_SLAB", 4);
            cut(r, in, "BAMBOO_MOSAIC_SLAB", 4);
            cut(r, in, "BAMBOO_FENCE", 2);
            cut(r, in, "BAMBOO_FENCE_GATE", 1);
            cut(r, in, "BAMBOO_DOOR", 1);
            cut(r, in, "BAMBOO_TRAPDOOR", 2);
            cut(r, in, "BAMBOO_BUTTON", 2);
            cut(r, in, "BAMBOO_PRESSURE_PLATE", 1);
            cut(r, in, "BAMBOO_SIGN", 1);
            cut(r, in, "BAMBOO_SHELF", 1);
        }
        cut(r, "BAMBOO_BLOCK", "STRIPPED_BAMBOO_BLOCK", 1);
        planks(r, "BAMBOO_PLANKS", "BAMBOO");
        cut(r, "BAMBOO_PLANKS", "BAMBOO_MOSAIC", 1);
        cut(r, "BAMBOO_MOSAIC", "BAMBOO_PLANKS", 1);
        cut(r, "BAMBOO_MOSAIC", "BAMBOO_MOSAIC_STAIRS", 1);
        cut(r, "BAMBOO_MOSAIC", "BAMBOO_MOSAIC_SLAB", 2);
    }

    private void planks(Map<String, Recipe> r, String planks, String w) {
        cut(r, planks, w + "_BUTTON", 1);
        cut(r, planks, w + "_FENCE", 1);
        cut(r, planks, w + "_SLAB", 2);
        cut(r, planks, w + "_STAIRS", 1);
        cut(r, planks, w + "_TRAPDOOR", 1);
    }

    private void stone(Map<String, Recipe> r) {
        inherit(r, "STONE", "COBBLESTONE");
        inherit(r, "DEEPSLATE", "COBBLED_DEEPSLATE");
        cut(r, "MOSSY_COBBLESTONE", "COBBLESTONE", 1);
        cut(r, "MOSSY_COBBLESTONE_STAIRS", "COBBLESTONE_STAIRS", 1);
        cut(r, "MOSSY_COBBLESTONE_SLAB", "COBBLESTONE_SLAB", 1);
        cut(r, "MOSSY_COBBLESTONE_WALL", "COBBLESTONE_WALL", 1);
        cut(r, "MOSSY_STONE_BRICKS", "STONE_BRICKS", 1);
        cut(r, "MOSSY_STONE_BRICK_STAIRS", "STONE_BRICK_STAIRS", 1);
        cut(r, "MOSSY_STONE_BRICK_SLAB", "STONE_BRICK_SLAB", 1);
        cut(r, "MOSSY_STONE_BRICK_WALL", "STONE_BRICK_WALL", 1);
        String[][] polished = {{"POLISHED_ANDESITE", "ANDESITE"}, {"POLISHED_DIORITE", "DIORITE"},
            {"POLISHED_GRANITE", "GRANITE"}, {"POLISHED_TUFF", "TUFF"}, {"POLISHED_BLACKSTONE", "BLACKSTONE"},
            {"POLISHED_DEEPSLATE", "COBBLED_DEEPSLATE"}, {"POLISHED_BASALT", "BASALT"}};
        for (String[] p : polished) {
            cut(r, p[0], p[1], 1);
            for (String suffix : new String[] {"_STAIRS", "_SLAB", "_WALL"}) cut(r, p[0] + suffix, p[1] + suffix, 1);
        }
    }

    /** {@code from} can be cut into {@code base} and everything {@code base} can be cut into. */
    private void inherit(Map<String, Recipe> r, String from, String base) {
        cut(r, from, base, 1);
        Material b = Material.matchMaterial(base);
        if (b == null) return;
        for (ItemStack out : vanillaOutputs(b)) cut(r, from, out.getType().name(), out.getAmount());
    }

    private void copper(Map<String, Recipe> r) {
        for (String waxed : new String[] {"", "WAXED_"}) {
            for (String ox : OXIDATION) {
                String p = waxed + ox;
                String block = ox.isEmpty() ? waxed + "COPPER_BLOCK" : p + "COPPER";
                cut(r, block, p + "COPPER_BARS", 24);
                cut(r, block, p + "COPPER_CHAIN", 8);
                cut(r, block, p + "COPPER_DOOR", 2);
                cut(r, block, p + "COPPER_TRAPDOOR", 4);
                cut(r, block, p + "LIGHTNING_ROD", 4);
                String cutBlock = p + "CUT_COPPER";
                cut(r, cutBlock, p + "COPPER_BARS", 6);
                cut(r, cutBlock, p + "COPPER_CHAIN", 2);
                cut(r, cutBlock, p + "COPPER_TRAPDOOR", 1);
                cut(r, cutBlock, p + "LIGHTNING_ROD", 1);
                String chiseled = p + "CHISELED_COPPER";
                cut(r, chiseled, p + "COPPER_BARS", 6);
                cut(r, chiseled, p + "COPPER_CHAIN", 2);
                cut(r, chiseled, p + "COPPER_TRAPDOOR", 1);
                cut(r, chiseled, p + "CUT_COPPER", 1);
                cut(r, chiseled, p + "CUT_COPPER_SLAB", 2);
                cut(r, chiseled, p + "CUT_COPPER_STAIRS", 1);
                cut(r, chiseled, p + "LIGHTNING_ROD", 1);
                String grate = p + "COPPER_GRATE";
                cut(r, grate, p + "COPPER_BARS", 6);
                cut(r, grate, p + "COPPER_CHAIN", 2);
                cut(r, grate, p + "COPPER_TRAPDOOR", 1);
                cut(r, p + "COPPER_DOOR", p + "COPPER_TRAPDOOR", 2);
                String stairs = p + "CUT_COPPER_STAIRS";
                cut(r, stairs, p + "CHISELED_COPPER", 1);
                cut(r, stairs, p + "COPPER_BARS", 6);
                cut(r, stairs, p + "COPPER_CHAIN", 2);
                cut(r, stairs, p + "COPPER_TRAPDOOR", 1);
                cut(r, stairs, p + "CUT_COPPER_SLAB", 1);
                cut(r, stairs, p + "CUT_COPPER", 1);
                cut(r, stairs, p + "LIGHTNING_ROD", 1);
            }
        }
    }

    private void recycle(Map<String, Recipe> r) {
        List<String> woods = new ArrayList<>(List.of(WOODS));
        woods.add("BAMBOO");
        for (String w : woods) {
            String stairs = w + "_STAIRS";
            cut(r, stairs, w + "_PLANKS", 1);
            cut(r, stairs, w + "_SLAB", 1);
            cut(r, stairs, w + "_TRAPDOOR", 1);
            cut(r, stairs, w + "_BUTTON", 1);
            cut(r, stairs, w + "_FENCE", 1);
            String door = w + "_DOOR";
            cut(r, door, w + "_BUTTON", 2);
            cut(r, door, w + "_FENCE", 2);
            cut(r, door, w + "_PRESSURE_PLATE", 1);
            cut(r, door, w + "_SIGN", 1);
            cut(r, door, w + "_SLAB", 1);
            cut(r, door, w + "_TRAPDOOR", 2);
            cut(r, w + "_TRAPDOOR", w + "_PRESSURE_PLATE", 1);
            cut(r, w + "_FENCE", w + "_BUTTON", 1);
            cut(r, w + "_FENCE_GATE", w + "_BUTTON", 2);
        }
        cut(r, "IRON_DOOR", "IRON_TRAPDOOR", 2);
        // stone-like stairs: back to the full block, a slab and the wall
        for (Material m : Material.values()) {
            String n = m.name();
            if (m.isLegacy() || !n.endsWith("_STAIRS") || n.contains("COPPER")) continue;
            String base = n.substring(0, n.length() - "_STAIRS".length());
            if (woods.stream().anyMatch(w -> base.equals(w) || base.equals(w + "_MOSAIC"))) continue;
            String full = null;
            for (String candidate : new String[] {base, base + "S", base + "_BLOCK"}) {
                Material f = Material.matchMaterial(candidate);
                if (f != null && f.isBlock() && f.isSolid()) {
                    full = candidate;
                    break;
                }
            }
            if (full == null) continue;
            cut(r, n, full, 1);
            cut(r, n, base + "_SLAB", 1);
            cut(r, n, base + "_WALL", 1);
        }
    }

    // ------------------------------------------------------------------ invisible item frames

    private Recipe frameRecipe(NamespacedKey key, Material frame) {
        ShapedRecipe r = new ShapedRecipe(key, invisibleFrame(frame, 8));
        r.shape("FFF", "FPF", "FFF");
        r.setIngredient('F', frame);
        r.setIngredient('P', new RecipeChoice.MaterialChoice(Material.POTION, Material.SPLASH_POTION, Material.LINGERING_POTION));
        return r;
    }

    ItemStack invisibleFrame(Material frame, int amount) {
        ItemStack it = new ItemStack(frame, amount);
        ItemMeta meta = it.getItemMeta();
        meta.itemName(txt(frame == Material.GLOW_ITEM_FRAME ? "§fMoldura brilhante invisível" : "§fMoldura invisível"));
        meta.lore(List.of(txt("§7Some quando tem um item dentro."), txt("§7Vazia, ela aparece.")));
        meta.getPersistentDataContainer().set(frameKey, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(meta);
        return it;
    }

    private boolean isInvisibleFrame(ItemStack it) {
        return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(frameKey);
    }

    private boolean isInvisibleFrame(Entity e) {
        return e instanceof ItemFrame f && f.getPersistentDataContainer().has(frameKey);
    }

    /** Only a potion of invisibility makes the frames. */
    @EventHandler
    public void onPrepare(PrepareItemCraftEvent e) {
        if (!(e.getRecipe() instanceof ShapedRecipe r)) return;
        if (!r.getKey().equals(frameRecipe) && !r.getKey().equals(glowFrameRecipe)) return;
        ItemStack potion = e.getInventory().getMatrix()[4];
        if (!isInvisibility(potion)) e.getInventory().setResult(null);
    }

    private static boolean isInvisibility(ItemStack it) {
        if (it == null || !(it.getItemMeta() instanceof PotionMeta pm)) return false;
        PotionType base = pm.getBasePotionType();
        if (base == PotionType.INVISIBILITY || base == PotionType.LONG_INVISIBILITY) return true;
        for (PotionEffect fx : pm.getCustomEffects()) if (fx.getType().equals(PotionEffectType.INVISIBILITY)) return true;
        return false;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlaceFrame(HangingPlaceEvent e) {
        if (!(e.getEntity() instanceof ItemFrame f) || !isInvisibleFrame(e.getItemStack())) return;
        f.getPersistentDataContainer().set(frameKey, PersistentDataType.BYTE, (byte) 1);
        f.setVisible(true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFrameChange(io.papermc.paper.event.player.PlayerItemFrameChangeEvent e) {
        if (isInvisibleFrame(e.getItemFrame())) refreshLater(e.getItemFrame());
    }

    /** Hit, arrow or explosion knocking the item out. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFrameDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof ItemFrame f && isInvisibleFrame(f)) refreshLater(f);
    }

    private void refreshLater(ItemFrame f) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (f.isValid()) f.setVisible(f.getItem().getType().isAir());
        });
    }

    /** Breaking it gives the invisible frame back, not a normal one. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreakFrame(HangingBreakEvent e) {
        if (!(e.getEntity() instanceof ItemFrame f) || !isInvisibleFrame(f)) return;
        e.setCancelled(true);
        boolean creative = e instanceof HangingBreakByEntityEvent be && be.getRemover() instanceof Player p
            && p.getGameMode() == GameMode.CREATIVE;
        Location at = f.getLocation();
        ItemStack inside = f.getItem();
        if (!inside.getType().isAir() && !creative && Math.random() < f.getItemDropChance()) {
            f.getWorld().dropItemNaturally(at, inside);
        }
        if (!creative) {
            Material type = f.getType() == org.bukkit.entity.EntityType.GLOW_ITEM_FRAME ? Material.GLOW_ITEM_FRAME : Material.ITEM_FRAME;
            f.getWorld().dropItemNaturally(at, invisibleFrame(type, 1));
        }
        f.getWorld().playSound(at, Sound.ENTITY_ITEM_FRAME_BREAK, 1f, 1f);
        f.remove();
    }

    private static Component txt(String legacy) {
        return LegacyComponentSerializer.legacySection().deserialize(legacy).decoration(TextDecoration.ITALIC, false);
    }
}
