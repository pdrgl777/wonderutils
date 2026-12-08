package br.wonder.utils;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.BannerPatternLayers;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.block.banner.Pattern;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType.SlotType;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionType;

/**
 * Actions that in the world are "physical" (an axe on a log, water on concrete powder, bone meal
 * on moss...) done in the crafting grid, the 2x2 one in the inventory or a crafting table.
 *
 * Put the tool (or bucket, bottle, bone meal) and a stack of the item in the grid: the result slot
 * shows the whole stack converted. Taking it converts everything in one go; the tool stays in the
 * grid and loses 1 durability per item, stopping before it would break.
 *
 * These are not real recipes: the result is computed here and taking it is done here too (the
 * click is cancelled and the grid is changed by hand), so the game never consumes the grid by its
 * own rules. Vanilla recipes always win: if the grid matches one, nothing here runs.
 */
final class CraftActionsModule implements Listener {

    enum Act {
        DESCASCAR("descascar-madeira"), RASPAR("raspar-cobre"), CERA("tirar-cera"),
        CAMINHO("caminho-de-terra"), TERRA_GROSSA("terra-grossa"), TERRA_ENRAIZADA("terra-enraizada"),
        ABOBORA("esculpir-abobora"), TEIA("teia-em-linha"), PEDRA("quebrar-pedra"),
        CONCRETO("concreto"), GARRAFAS("encher-garrafas"), ESPONJA("molhar-esponja"), OBSIDIANA("obsidiana"),
        LAMA("lama"), LAVAR("lavar-itens"),
        FLORES("duplicar-flores"), MUSGO("espalhar-musgo"), NYLIUM("espalhar-nylium");

        final String key;

        Act(String key) {
            this.key = key;
        }
    }

    private enum Tool { AXE, SHOVEL, HOE, SHEARS, SWORD, PICKAXE }

    /** What a tool does to one item: the result, an optional by-product per item, and a sound. */
    private record Conv(Act act, Material result, Material extra, int extraPer, Sound sound) {}

    /** Changes the grid for k items and returns what goes straight to the player's inventory. */
    private interface Applier {
        List<ItemStack> apply(int k, Player p, ItemStack[] grid);
    }

    /** A match: one unit of the result, how many units can be made at most, and how to do it. */
    private record Plan(ItemStack unit, int max, Sound sound, Applier applier) {}

    private static final Set<Material> PATHABLE = EnumSet.of(Material.GRASS_BLOCK, Material.DIRT,
        Material.COARSE_DIRT, Material.PODZOL, Material.MYCELIUM, Material.ROOTED_DIRT);
    private static final Set<Material> MUDDABLE = EnumSet.of(Material.DIRT, Material.COARSE_DIRT, Material.ROOTED_DIRT);
    private static final Set<Material> TALL_FLOWERS = EnumSet.of(Material.SUNFLOWER, Material.LILAC,
        Material.ROSE_BUSH, Material.PEONY);

    private final Plugin plugin;
    private final EnumSet<Act> acts = EnumSet.noneOf(Act.class);
    private boolean enabled;
    private int maxPerCraft = 64;
    private int perBoneMeal = 8;

    CraftActionsModule(Plugin plugin) {
        this.plugin = plugin;
    }

    void configure(boolean enabled, int maxPerCraft, int perBoneMeal, Map<Act, Boolean> on) {
        this.enabled = enabled;
        this.maxPerCraft = maxPerCraft;
        this.perBoneMeal = perBoneMeal;
        acts.clear();
        for (Map.Entry<Act, Boolean> e : on.entrySet()) if (e.getValue()) acts.add(e.getKey());
    }

    // ------------------------------------------------------------------ events

    @EventHandler(priority = EventPriority.HIGH)
    public void onPrepare(PrepareItemCraftEvent e) {
        if (!enabled || e.getRecipe() != null) return;
        Plan plan = match(e.getInventory().getMatrix());
        if (plan != null) e.getInventory().setResult(plan.unit().asQuantity(plan.max()));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTake(InventoryClickEvent e) {
        if (e.getSlotType() != SlotType.RESULT) return;
        if (!(e.getView().getTopInventory() instanceof CraftingInventory inv)) return;
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (inv.getRecipe() != null) return; // a real recipe: vanilla handles it

        ItemStack[] grid = inv.getMatrix();
        Plan plan = enabled ? match(grid) : null;
        ItemStack shown = inv.getResult();
        if (plan == null) {
            // No recipe and nothing of ours: if something is still shown (an option was just
            // turned off), don't let the game hand it out with its own rules.
            if (shown != null && !shown.getType().isAir()) {
                e.setCancelled(true);
                inv.setResult(null);
                Bukkit.getScheduler().runTask(plugin, p::updateInventory);
            }
            return;
        }
        e.setCancelled(true);

        ItemStack unit = plan.unit();
        ItemStack cursor = p.getItemOnCursor();
        boolean cursorEmpty = cursor.getType().isAir();
        int k;
        switch (e.getClick()) {
            case LEFT, RIGHT -> {
                if (cursorEmpty) k = plan.max();
                else if (cursor.isSimilar(unit)) k = Math.min(plan.max(), cursor.getMaxStackSize() - cursor.getAmount());
                else k = 0;
            }
            case SHIFT_LEFT, SHIFT_RIGHT -> k = Math.min(plan.max(), spaceFor(p.getInventory(), unit));
            default -> k = 0;
        }
        if (k <= 0) return;

        List<ItemStack> extras = plan.applier().apply(k, p, grid);
        inv.setMatrix(grid);
        ItemStack out = unit.asQuantity(k);
        if (e.isShiftClick()) {
            give(p, List.of(out));
        } else if (cursorEmpty) {
            p.setItemOnCursor(out);
        } else {
            cursor.setAmount(cursor.getAmount() + k);
            p.setItemOnCursor(cursor);
        }
        give(p, extras);
        p.playSound(p, plan.sound(), 0.8f, 1.0f);

        Bukkit.getScheduler().runTask(plugin, () -> {
            if (inv.getRecipe() == null) {
                Plan next = enabled ? match(inv.getMatrix()) : null;
                inv.setResult(next == null ? null : next.unit().asQuantity(next.max()));
            }
            p.updateInventory();
        });
    }

    // ------------------------------------------------------------------ matching

    private Plan match(ItemStack[] grid) {
        List<Integer> filled = new ArrayList<>();
        for (int i = 0; i < grid.length; i++) {
            if (grid[i] != null && !grid[i].getType().isAir()) filled.add(i);
        }
        if (filled.size() < 2) return null;
        Plan plan = toolPlan(grid, filled);
        if (plan == null) plan = bucketPlan(grid, filled);
        if (plan == null) plan = bottlePlan(grid, filled);
        if (plan == null) plan = boneMealPlan(grid, filled);
        if (plan == null) return null;
        int max = Math.min(plan.max(), Math.min(maxPerCraft, plan.unit().getMaxStackSize()));
        return max <= 0 ? null : new Plan(plan.unit(), max, plan.sound(), plan.applier());
    }

    /** Tool + one stack: axe, shovel, hoe, shears, sword or pickaxe. */
    private Plan toolPlan(ItemStack[] grid, List<Integer> filled) {
        if (filled.size() != 2) return null;
        int a = filled.get(0), b = filled.get(1);
        Tool ta = toolOf(grid[a]), tb = toolOf(grid[b]);
        int t, o;
        Tool tool;
        if (ta != null && tb == null) {
            t = a; o = b; tool = ta;
        } else if (tb != null && ta == null) {
            t = b; o = a; tool = tb;
        } else {
            return null;
        }
        ItemStack toolItem = grid[t], target = grid[o];
        Conv c = convert(tool, target.getType());
        if (c == null || !acts.contains(c.act()) || toolItem.getAmount() != 1) return null;
        int max = Math.min(target.getAmount(), usesLeft(toolItem));
        return new Plan(new ItemStack(c.result()), max, c.sound(), (k, p, g) -> {
            g[o] = minus(target, k);
            ItemStack worn = toolItem.clone();
            for (int i = 0; i < k && !worn.getType().isAir(); i++) worn = worn.damage(1, p);
            g[t] = worn.getType().isAir() ? null : worn;
            List<ItemStack> extras = new ArrayList<>();
            if (c.extra() != null) extras.add(new ItemStack(c.extra(), c.extraPer() * k));
            return extras;
        });
    }

    private static Tool toolOf(ItemStack item) {
        String n = item.getType().name();
        if (item.getType() == Material.SHEARS) return Tool.SHEARS;
        if (n.endsWith("_PICKAXE")) return Tool.PICKAXE;
        if (n.endsWith("_AXE")) return Tool.AXE;
        if (n.endsWith("_SHOVEL")) return Tool.SHOVEL;
        if (n.endsWith("_HOE")) return Tool.HOE;
        if (n.endsWith("_SWORD")) return Tool.SWORD;
        return null;
    }

    private static Conv convert(Tool tool, Material m) {
        String n = m.name();
        switch (tool) {
            case AXE -> {
                if (n.startsWith("WAXED_")) {
                    Material r = item(n.substring("WAXED_".length()));
                    return r == null ? null : new Conv(Act.CERA, r, null, 0, Sound.ITEM_AXE_WAX_OFF);
                }
                Material older = lessOxidized(n);
                if (older != null) return new Conv(Act.RASPAR, older, null, 0, Sound.ITEM_AXE_SCRAPE);
                if (!n.startsWith("STRIPPED_") && (n.endsWith("_LOG") || n.endsWith("_WOOD") || n.endsWith("_STEM")
                    || n.endsWith("_HYPHAE") || n.equals("BAMBOO_BLOCK"))) {
                    Material r = item("STRIPPED_" + n);
                    return r == null ? null : new Conv(Act.DESCASCAR, r, null, 0, Sound.ITEM_AXE_STRIP);
                }
                return null;
            }
            case SHOVEL -> {
                return PATHABLE.contains(m) ? new Conv(Act.CAMINHO, Material.DIRT_PATH, null, 0, Sound.ITEM_SHOVEL_FLATTEN) : null;
            }
            case HOE -> {
                if (m == Material.COARSE_DIRT) return new Conv(Act.TERRA_GROSSA, Material.DIRT, null, 0, Sound.ITEM_HOE_TILL);
                if (m == Material.ROOTED_DIRT) return new Conv(Act.TERRA_ENRAIZADA, Material.DIRT, Material.HANGING_ROOTS, 1, Sound.ITEM_HOE_TILL);
                return null;
            }
            case SHEARS -> {
                return m == Material.PUMPKIN
                    ? new Conv(Act.ABOBORA, Material.CARVED_PUMPKIN, Material.PUMPKIN_SEEDS, 4, Sound.BLOCK_PUMPKIN_CARVE) : null;
            }
            case SWORD -> {
                return m == Material.COBWEB ? new Conv(Act.TEIA, Material.STRING, null, 0, Sound.BLOCK_COBWEB_BREAK) : null;
            }
            case PICKAXE -> {
                if (m == Material.STONE) return new Conv(Act.PEDRA, Material.COBBLESTONE, null, 0, Sound.BLOCK_STONE_BREAK);
                if (m == Material.DEEPSLATE) return new Conv(Act.PEDRA, Material.COBBLED_DEEPSLATE, null, 0, Sound.BLOCK_STONE_BREAK);
                return null;
            }
        }
        return null;
    }

    /** Oxidized → weathered → exposed → normal. Works for every copper block, also future ones. */
    private static Material lessOxidized(String n) {
        String[][] stages = {{"EXPOSED_", ""}, {"WEATHERED_", "EXPOSED_"}, {"OXIDIZED_", "WEATHERED_"}};
        for (String[] s : stages) {
            if (!n.startsWith(s[0])) continue;
            String rest = n.substring(s[0].length());
            Material r = item(s[1] + rest);
            if (r == null && s[1].isEmpty() && rest.equals("COPPER")) r = Material.COPPER_BLOCK;
            return r;
        }
        return null;
    }

    /** Water bucket + one stack. */
    private Plan bucketPlan(ItemStack[] grid, List<Integer> filled) {
        if (filled.size() != 2) return null;
        int a = filled.get(0), b = filled.get(1);
        int w, o;
        if (grid[a].getType() == Material.WATER_BUCKET) {
            w = a; o = b;
        } else if (grid[b].getType() == Material.WATER_BUCKET) {
            w = b; o = a;
        } else {
            return null;
        }
        ItemStack other = grid[o];
        Material ot = other.getType();
        if (ot.name().endsWith("_CONCRETE_POWDER") && acts.contains(Act.CONCRETO)) {
            Material r = item(ot.name().replace("_CONCRETE_POWDER", "_CONCRETE"));
            if (r == null) return null;
            return new Plan(new ItemStack(r), other.getAmount(), Sound.ITEM_BUCKET_EMPTY, (k, p, g) -> {
                g[o] = minus(other, k);
                return List.of();
            });
        }
        if (ot == Material.GLASS_BOTTLE && acts.contains(Act.GARRAFAS)) {
            return new Plan(waterBottle(), 1, Sound.ITEM_BOTTLE_FILL, (k, p, g) -> {
                int n = Math.min(3, other.getAmount());
                g[o] = minus(other, n);
                g[w] = new ItemStack(Material.BUCKET);
                List<ItemStack> extras = new ArrayList<>();
                for (int i = 1; i < n; i++) extras.add(waterBottle());
                return extras;
            });
        }
        if (ot == Material.SPONGE && acts.contains(Act.ESPONJA)) {
            return new Plan(new ItemStack(Material.WET_SPONGE), 1, Sound.ITEM_BUCKET_EMPTY, (k, p, g) -> {
                g[o] = minus(other, 1);
                g[w] = new ItemStack(Material.BUCKET);
                return List.of();
            });
        }
        if (ot == Material.LAVA_BUCKET && acts.contains(Act.OBSIDIANA)) {
            return new Plan(new ItemStack(Material.OBSIDIAN), 1, Sound.BLOCK_LAVA_EXTINGUISH, (k, p, g) -> {
                g[o] = new ItemStack(Material.BUCKET);
                return List.of();
            });
        }
        return null;
    }

    /** One or more water bottles + one stack: mud, or washing dyed/patterned items. */
    private Plan bottlePlan(ItemStack[] grid, List<Integer> filled) {
        List<Integer> bottles = new ArrayList<>();
        int t = -1;
        for (int i : filled) {
            if (isWaterBottle(grid[i])) bottles.add(i);
            else if (t < 0) t = i;
            else return null;
        }
        if (t < 0 || bottles.isEmpty()) return null;
        ItemStack target = grid[t];
        int slot = t;
        Applier useBottles = (k, p, g) -> {
            g[slot] = minus(target, k);
            for (int i = 0; i < k; i++) g[bottles.get(i)] = new ItemStack(Material.GLASS_BOTTLE);
            return List.of();
        };
        int max = Math.min(bottles.size(), target.getAmount());
        if (MUDDABLE.contains(target.getType()) && acts.contains(Act.LAMA)) {
            return new Plan(new ItemStack(Material.MUD), max, Sound.ITEM_BOTTLE_EMPTY, useBottles);
        }
        if (acts.contains(Act.LAVAR)) {
            ItemStack washed = washed(target);
            if (washed != null) return new Plan(washed, max, Sound.ITEM_BOTTLE_EMPTY, useBottles);
        }
        return null;
    }

    /** Like a cauldron: dyed leather loses its colour, a coloured shulker turns plain, a banner loses its top pattern. */
    private static ItemStack washed(ItemStack item) {
        if (item.hasData(DataComponentTypes.DYED_COLOR)) {
            ItemStack c = item.asOne();
            c.unsetData(DataComponentTypes.DYED_COLOR);
            return c;
        }
        String n = item.getType().name();
        if (n.endsWith("_SHULKER_BOX")) return item.asOne().withType(Material.SHULKER_BOX);
        if (n.endsWith("_BANNER") && item.hasData(DataComponentTypes.BANNER_PATTERNS)) {
            BannerPatternLayers layers = item.getData(DataComponentTypes.BANNER_PATTERNS);
            if (layers == null || layers.patterns().isEmpty()) return null;
            List<Pattern> fewer = new ArrayList<>(layers.patterns());
            fewer.remove(fewer.size() - 1);
            ItemStack c = item.asOne();
            c.setData(DataComponentTypes.BANNER_PATTERNS, BannerPatternLayers.bannerPatternLayers(fewer));
            return c;
        }
        return null;
    }

    /** Bone meal + tall flower, or bone meal + moss/nylium + the block it spreads onto. */
    private Plan boneMealPlan(ItemStack[] grid, List<Integer> filled) {
        int bm = -1;
        List<Integer> others = new ArrayList<>();
        for (int i : filled) {
            if (grid[i].getType() == Material.BONE_MEAL && bm < 0) bm = i;
            else others.add(i);
        }
        if (bm < 0) return null;
        ItemStack meal = grid[bm];
        int mealSlot = bm;

        if (others.size() == 1 && TALL_FLOWERS.contains(grid[others.get(0)].getType()) && acts.contains(Act.FLORES)) {
            Material flower = grid[others.get(0)].getType();
            return new Plan(new ItemStack(flower), meal.getAmount(), Sound.ITEM_BONE_MEAL_USE, (k, p, g) -> {
                g[mealSlot] = minus(meal, k);
                return List.of();
            });
        }
        if (others.size() != 2) return null;
        int x = others.get(0), y = others.get(1);
        for (int pass = 0; pass < 2; pass++) {
            int source = pass == 0 ? x : y, target = pass == 0 ? y : x;
            Material s = grid[source].getType(), tm = grid[target].getType();
            Material result = null;
            if (s == Material.MOSS_BLOCK && tm != Material.MOSS_BLOCK && Tag.MOSS_REPLACEABLE.isTagged(tm)
                && acts.contains(Act.MUSGO)) {
                result = Material.MOSS_BLOCK;
            } else if (Tag.NYLIUM.isTagged(s) && tm == Material.NETHERRACK && acts.contains(Act.NYLIUM)) {
                result = s;
            }
            if (result == null) continue;
            ItemStack blocks = grid[target];
            int max = (int) Math.min(blocks.getAmount(), (long) meal.getAmount() * perBoneMeal);
            int per = perBoneMeal;
            return new Plan(new ItemStack(result), max, Sound.ITEM_BONE_MEAL_USE, (k, p, g) -> {
                g[target] = minus(blocks, k);
                g[mealSlot] = minus(meal, (k + per - 1) / per);
                return List.of();
            });
        }
        return null;
    }

    // ------------------------------------------------------------------ helpers

    /** How many more times the tool can be used without breaking (it always keeps 1 durability). */
    private static int usesLeft(ItemStack tool) {
        if (tool.hasData(DataComponentTypes.UNBREAKABLE)) return Integer.MAX_VALUE;
        if (!(tool.getItemMeta() instanceof Damageable d)) return Integer.MAX_VALUE;
        int max = d.hasMaxDamage() ? d.getMaxDamage() : tool.getType().getMaxDurability();
        if (max <= 0) return Integer.MAX_VALUE;
        return Math.max(0, max - d.getDamage() - 1);
    }

    private static Material item(String name) {
        Material m = Material.getMaterial(name);
        return m != null && m.isItem() ? m : null;
    }

    private static ItemStack minus(ItemStack stack, int n) {
        int left = stack.getAmount() - n;
        return left <= 0 ? null : stack.asQuantity(left);
    }

    private static ItemStack waterBottle() {
        ItemStack it = new ItemStack(Material.POTION);
        PotionMeta meta = (PotionMeta) it.getItemMeta();
        meta.setBasePotionType(PotionType.WATER);
        it.setItemMeta(meta);
        return it;
    }

    private static boolean isWaterBottle(ItemStack it) {
        return it.getType() == Material.POTION && it.getItemMeta() instanceof PotionMeta pm
            && pm.getBasePotionType() == PotionType.WATER && !pm.hasCustomEffects();
    }

    /** Room for this item in the 36 main slots (hotbar + backpack). */
    private static int spaceFor(PlayerInventory inv, ItemStack unit) {
        int space = 0, max = unit.getMaxStackSize();
        ItemStack[] storage = inv.getStorageContents();
        for (ItemStack s : storage) {
            if (s == null || s.getType().isAir()) space += max;
            else if (s.isSimilar(unit)) space += Math.max(0, max - s.getAmount());
        }
        return space;
    }

    /** Puts items in the inventory; whatever doesn't fit falls at the player's feet. */
    private static void give(Player p, List<ItemStack> items) {
        for (ItemStack item : items) {
            if (item == null || item.getType().isAir()) continue;
            for (ItemStack left : p.getInventory().addItem(item).values()) {
                int max = left.getMaxStackSize();
                for (int n = left.getAmount(); n > 0; n -= max) {
                    p.getWorld().dropItem(p.getLocation(), left.asQuantity(Math.min(max, n)));
                }
            }
        }
    }
}
