package br.wonder.utils;

import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.damage.DamageSource;
import org.bukkit.entity.Entity;
import org.bukkit.entity.TextDisplay;
import org.bukkit.Color;
import com.destroystokyo.paper.event.player.PlayerJumpEvent;
import org.bukkit.event.player.PlayerToggleSprintEvent;
import org.bukkit.entity.Shulker;
import io.papermc.paper.entity.TeleportFlag;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * Revive: a player who would die falls down instead and has some seconds for someone to pick them
 * up (sneaking next to them). While down they crawl, can't do anything, and nothing hurts them
 * except fire, lava, the void and /kill. Holding sneak gives up. If time runs out they die for real,
 * with the original cause (so the grave and the death message come out right).
 */
final class ReviveModule implements Listener {

    /** These kill straight away, no falling down. */
    private static final Set<DamageCause> DIRECT = EnumSet.of(DamageCause.LAVA, DamageCause.FIRE, DamageCause.FIRE_TICK,
        DamageCause.VOID, DamageCause.KILL, DamageCause.SUICIDE);
    private static final int TICK = 2;

    private final class Down {
        final long until;
        final DamageSource source;
        int giveUp;
        final Map<UUID, Integer> helpers = new HashMap<>();
        /** A tiny invisible shulker over their head (riding an empty display), so their own game lies them down. */
        TextDisplay seat;
        Shulker roof;
        boolean bedrock;

        Down(long until, DamageSource source) {
            this.until = until;
            this.source = source;
        }
    }

    private final Plugin plugin;
    private final NamespacedKey slowKey, jumpKey, reachKey;
    private BukkitTask follow;
    private final Map<UUID, Down> down = new HashMap<>();
    private final Set<UUID> finishing = new java.util.HashSet<>();
    private BukkitTask task;

    private boolean enabled = true;
    private int seconds = 30;
    private int reviveTicks = 100;
    private int giveUpTicks = 60;
    private double reviveHealth = 10;
    private double downHealth = 6;

    ReviveModule(Plugin plugin) {
        this.plugin = plugin;
        this.slowKey = new NamespacedKey(plugin, "caido_lento");
        this.jumpKey = new NamespacedKey(plugin, "caido_sem_pulo");
        this.reachKey = new NamespacedKey(plugin, "caido_sem_alcance");
    }

    void configure(boolean enabled, int seconds, int reviveSeconds, int giveUpSeconds, int health, int downHearts) {
        this.downHealth = downHearts * 2;
        this.enabled = enabled;
        this.seconds = seconds;
        this.reviveTicks = reviveSeconds * 20;
        this.giveUpTicks = giveUpSeconds * 20;
        this.reviveHealth = health;
        if (!enabled) stop();
    }

    /** Server stopping or function turned off: everyone who is down gets up. */
    void stop() {
        for (UUID id : List.copyOf(down.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) standUp(p, false);
            else down.remove(id);
        }
        if (task != null) task.cancel();
        task = null;
        if (follow != null) follow.cancel();
        follow = null;
    }

    boolean isDown(Player p) {
        return down.containsKey(p.getUniqueId());
    }

    // ------------------------------------------------------------------ falling down

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        if (finishing.contains(p.getUniqueId())) return;
        if (isDown(p)) {
            // only another player can finish them off (PvP); everything else stays off
            if (!DIRECT.contains(e.getCause()) && !byPlayer(e)) e.setCancelled(true);
            return;
        }
        if (!enabled || DIRECT.contains(e.getCause())) return;
        if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) return;
        if (e.getFinalDamage() < p.getHealth()) return;
        if (holdsTotem(p)) return; // the totem saves them as usual
        e.setCancelled(true);
        fall(p, e.getDamageSource());
    }

    /** A hit or a shot from a player who is up. */
    private boolean byPlayer(EntityDamageEvent e) {
        if (!(e instanceof EntityDamageByEntityEvent by)) return false;
        Entity damager = by.getDamager();
        if (damager instanceof Projectile pr && pr.getShooter() instanceof Entity shooter) damager = shooter;
        return damager instanceof Player o && !o.equals(e.getEntity()) && !isDown(o);
    }

    private static boolean holdsTotem(Player p) {
        return p.getInventory().getItemInMainHand().getType() == Material.TOTEM_OF_UNDYING
            || p.getInventory().getItemInOffHand().getType() == Material.TOTEM_OF_UNDYING;
    }

    private void fall(Player p, DamageSource source) {
        Down d = new Down(System.currentTimeMillis() + seconds * 1000L, source);
        d.bedrock = bedrock(p);
        down.put(p.getUniqueId(), d);
        AttributeInstance maxHealth = p.getAttribute(Attribute.MAX_HEALTH);
        p.setHealth(Math.min(maxHealth == null ? 20 : maxHealth.getValue(), downHealth));
        p.setFireTicks(0);
        p.setSprinting(false);
        p.setPose(Pose.SWIMMING, true);
        // Java crawls under the barriers (crawling is already slow); Bedrock walks, so it slows down more
        modifier(p, Attribute.MOVEMENT_SPEED, slowKey, d.bedrock ? -0.7 : -0.3);
        // the game doesn't even let them aim at blocks or entities (no cracks, no hand swinging)
        modifier(p, Attribute.BLOCK_INTERACTION_RANGE, reachKey, -1.0);
        modifier(p, Attribute.ENTITY_INTERACTION_RANGE, reachKey, -1.0);
        roof(p, d);
        weak(p);
        modifier(p, Attribute.JUMP_STRENGTH, jumpKey, -1.0);
        for (Entity e : p.getNearbyEntities(48, 24, 48)) {
            if (e instanceof Mob m && p.equals(m.getTarget())) m.setTarget(null);
        }
        p.showTitle(Title.title(txt("§c§lVocê caiu!"), txt("§7Alguém pode te levantar agachando do seu lado"),
            Title.Times.times(Duration.ofMillis(200), Duration.ofSeconds(3), Duration.ofMillis(500))));
        p.playSound(p, Sound.ENTITY_PLAYER_HURT, 1f, 0.6f);
        for (Player o : p.getWorld().getPlayers()) {
            if (o != p && o.getLocation().distanceSquared(p.getLocation()) <= 128 * 128) {
                o.sendMessage(txt("§c[Reviver] §f" + p.getName() + " §ccaiu! Agache do lado pra levantar."));
            }
        }
        if (task == null) task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, TICK, TICK);
        if (follow == null) follow = Bukkit.getScheduler().runTaskTimer(plugin, this::follow, 1L, 1L);
    }

    private static void modifier(Player p, Attribute a, NamespacedKey key, double amount) {
        AttributeInstance inst = p.getAttribute(a);
        if (inst == null) return;
        inst.removeModifier(key);
        inst.addTransientModifier(new AttributeModifier(key, amount, AttributeModifier.Operation.MULTIPLY_SCALAR_1,
            EquipmentSlotGroup.ANY));
    }

    private void clear(Player p) {
        Down d = down.remove(p.getUniqueId());
        if (d != null) unroof(d);
        p.sendHealthUpdate();
        AttributeInstance speed = p.getAttribute(Attribute.MOVEMENT_SPEED);
        if (speed != null) speed.removeModifier(slowKey);
        AttributeInstance jump = p.getAttribute(Attribute.JUMP_STRENGTH);
        if (jump != null) jump.removeModifier(jumpKey);
        for (Attribute a : List.of(Attribute.BLOCK_INTERACTION_RANGE, Attribute.ENTITY_INTERACTION_RANGE)) {
            AttributeInstance reach = p.getAttribute(a);
            if (reach != null) reach.removeModifier(reachKey);
        }
        p.setPose(Pose.STANDING, false);
        p.sendActionBar(Component.empty());
    }

    // ------------------------------------------------------------------ every 2 ticks

    private void tick() {
        if (down.isEmpty()) {
            if (task != null) task.cancel();
            task = null;
            if (follow != null) follow.cancel();
            follow = null;
            return;
        }
        long now = System.currentTimeMillis();
        for (Map.Entry<UUID, Down> e : List.copyOf(down.entrySet())) {
            Player p = Bukkit.getPlayer(e.getKey());
            Down d = e.getValue();
            if (p == null || p.isDead()) {
                down.remove(e.getKey());
                continue;
            }
            weak(p);
            if (p.isSprinting()) p.setSprinting(false);
            if (now >= d.until) {
                die(p, "§cNinguém te levantou a tempo.");
                continue;
            }
            // giving up: holding sneak (the server reads the key, so it works lying down too)
            if (p.getCurrentInput().isSneak()) d.giveUp += TICK;
            else d.giveUp = 0;
            if (d.giveUp >= giveUpTicks) {
                die(p, null);
                continue;
            }
            // someone sneaking next to them
            Player best = null;
            int bestTicks = 0;
            for (Player o : p.getWorld().getPlayers()) {
                if (o == p || isDown(o) || o.isDead() || o.getGameMode() == GameMode.SPECTATOR) {
                    d.helpers.remove(o.getUniqueId());
                    continue;
                }
                boolean helping = o.getLocation().distanceSquared(p.getLocation()) <= 2.5 * 2.5
                    && (o.isSneaking() || o.getCurrentInput().isSneak());
                if (!helping) {
                    d.helpers.remove(o.getUniqueId());
                    continue;
                }
                int t = d.helpers.merge(o.getUniqueId(), TICK, Integer::sum);
                if (t > bestTicks) {
                    best = o;
                    bestTicks = t;
                }
            }
            if (best != null && bestTicks >= reviveTicks) {
                revive(p, best);
                continue;
            }
            int left = (int) Math.ceil((d.until - now) / 1000.0);
            if (best != null) {
                String bar = bar(bestTicks, reviveTicks);
                p.sendActionBar(txt("§a" + best.getName() + " está te levantando " + bar));
                best.sendActionBar(txt("§aLevantando " + p.getName() + " " + bar));
            } else if (d.giveUp > 0) {
                p.sendActionBar(txt("§cDesistindo " + bar(d.giveUp, giveUpTicks)));
            } else {
                p.sendActionBar(txt("§cCaído: §f" + left + "s §7· segure agachar pra desistir"));
            }
        }
    }

    /**
     * The game only lies a player down on their own screen when something solid is over their head.
     * Same trick as Simple Revive: a 1/16-size invisible shulker, riding an empty display so it isn't
     * stuck to the block grid, follows 1.2 blocks over their feet every tick. It's tiny and moves with
     * them, so unlike blocks it never gets in the way of steps, slabs or holes.
     */
    private void roof(Player p, Down d) {
        if (d.bedrock) return; // Bedrock decides on its own when to lie down; it just walks slowly
        Location at = roofSpot(p);
        World w = p.getWorld();
        d.seat = w.spawn(at, TextDisplay.class, e -> {
            e.setPersistent(false);
            e.setTeleportDuration(0);
            e.text(Component.empty());
            e.setDefaultBackground(false);
            e.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            e.setShadowed(false);
        });
        d.roof = w.spawn(at, Shulker.class, CreatureSpawnEvent.SpawnReason.CUSTOM, s -> {
            s.setAI(false);
            s.setSilent(true);
            s.setInvulnerable(true);
            s.setInvisible(true);
            s.setGravity(false);
            s.setPersistent(false);
            s.setRemoveWhenFarAway(false);
            AttributeInstance scale = s.getAttribute(Attribute.SCALE);
            if (scale != null) scale.setBaseValue(0.0625);
            s.getPersistentDataContainer().set(roofKey(), PersistentDataType.BYTE, (byte) 1);
        });
        if (!d.roof.isValid()) { // another plugin stopped the spawn: they just won't look lying down
            unroof(d);
            return;
        }
        d.seat.addPassenger(d.roof);
        // other Bedrock players don't need it
        for (Player o : Bukkit.getOnlinePlayers()) {
            if (o != p && bedrock(o)) {
                o.hideEntity(plugin, d.roof);
                o.hideEntity(plugin, d.seat);
            }
        }
    }

    private static Location roofSpot(Player p) {
        Location l = p.getLocation();
        return new Location(l.getWorld(), l.getX(), l.getY() + 1.2, l.getZ());
    }

    private void follow() {
        for (Map.Entry<UUID, Down> e : down.entrySet()) {
            Down d = e.getValue();
            if (d.seat == null) continue;
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null) continue;
            if (!d.seat.isValid() || !d.roof.isValid() || !d.seat.getWorld().equals(p.getWorld())) {
                unroof(d);
                roof(p, d);
                continue;
            }
            d.seat.teleport(roofSpot(p), TeleportFlag.EntityState.RETAIN_PASSENGERS);
        }
    }

    private static void unroof(Down d) {
        if (d.roof != null) d.roof.remove();
        if (d.seat != null) d.seat.remove();
        d.roof = null;
        d.seat = null;
    }

    private NamespacedKey roofKey() {
        return new NamespacedKey(plugin, "caido_teto");
    }

    /** Leftovers from a crash never stay around (they aren't saved, but just in case). */
    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent e) {
        for (Entity en : e.getEntities()) {
            if (en instanceof Shulker s && s.getPersistentDataContainer().has(roofKey())) {
                if (s.getVehicle() != null) s.getVehicle().remove();
                s.remove();
            }
        }
    }

    /** Bedrock ignores the jump attribute, so the jump itself is undone (Java never gets here). */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onJump(PlayerJumpEvent e) {
        if (isDown(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSprint(PlayerToggleSprintEvent e) {
        if (e.isSprinting() && isDown(e.getPlayer())) e.setCancelled(true);
    }

    /** Hits on the tiny shulker don't count (it's over the player's head). */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onRoofHit(EntityDamageEvent e) {
        if (e.getEntity() instanceof Shulker s && s.getPersistentDataContainer().has(roofKey())) e.setCancelled(true);
    }

    /** Shows little food on their screen so the game doesn't let them sprint (the real food stays). */
    private static void weak(Player p) {
        p.sendHealthUpdate(p.getHealth(), Math.min(6, p.getFoodLevel()), 0f);
    }

    private static boolean bedrock(Player p) {
        if (!Bukkit.getPluginManager().isPluginEnabled("floodgate")) return false;
        try {
            return BedrockForms.isBedrock(p);
        } catch (LinkageError e) {
            return false;
        }
    }

    private static String bar(int done, int total) {
        int filled = Math.min(10, done * 10 / Math.max(1, total));
        return "§a" + "|".repeat(filled) + "§8" + "|".repeat(10 - filled);
    }

    private void revive(Player p, Player helper) {
        standUp(p, true);
        p.sendMessage(txt("§a[Reviver] " + helper.getName() + " te levantou."));
        helper.sendMessage(txt("§a[Reviver] Você levantou " + p.getName() + "."));
        helper.sendActionBar(Component.empty());
        p.getWorld().playSound(p.getLocation(), Sound.ITEM_TOTEM_USE, 0.4f, 1.4f);
    }

    private void standUp(Player p, boolean heal) {
        clear(p);
        if (heal) {
            AttributeInstance max = p.getAttribute(Attribute.MAX_HEALTH);
            double cap = max == null ? 20 : max.getValue();
            p.setHealth(Math.max(1, Math.min(cap, reviveHealth)));
        }
    }

    /** Dies for real, from what knocked them down. */
    private void die(Player p, String message) {
        Down d = down.get(p.getUniqueId());
        clear(p);
        if (message != null) p.sendMessage(txt("§c[Reviver] " + message));
        finishing.add(p.getUniqueId());
        try {
            if (d != null && d.source != null) p.damage(1_000_000, d.source);
            else p.damage(1_000_000);
            if (!p.isDead()) p.setHealth(0);
        } finally {
            finishing.remove(p.getUniqueId());
        }
    }

    // ------------------------------------------------------------------ while down

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDeath(PlayerDeathEvent e) {
        if (isDown(e.getPlayer())) clear(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        if (isDown(e.getPlayer())) die(e.getPlayer(), null);
    }

    /** Down means no healing: not from food, not from potions. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onRegain(EntityRegainHealthEvent e) {
        if (e.getEntity() instanceof Player p && isDown(p)) e.setCancelled(true);
    }

    /** Mobs leave them alone. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTarget(EntityTargetLivingEntityEvent e) {
        if (e.getTarget() instanceof Player p && isDown(p)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        Entity damager = e.getDamager();
        if (damager instanceof Projectile pr && pr.getShooter() instanceof Entity shooter) damager = shooter;
        if (damager instanceof Player p && isDown(p)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onShoot(ProjectileLaunchEvent e) {
        if (e.getEntity().getShooter() instanceof Player p && isDown(p)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent e) {
        if (isDown(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        if (isDown(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (isDown(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (isDown(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onEat(PlayerItemConsumeEvent e) {
        if (isDown(e.getPlayer())) e.setCancelled(true);
    }

    private static Component txt(String legacy) {
        return LegacyComponentSerializer.legacySection().deserialize(legacy);
    }
}
