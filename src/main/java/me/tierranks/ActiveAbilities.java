package me.tierranks;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.AbstractVillager;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageModifier;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.SoundStop;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Active abilities. Press F (swap-hands key) or use /ability.
 */
public class ActiveAbilities implements Listener {

    // ====== TWEAK THESE TO BALANCE ======
    private static final long F_COOLDOWN_MS = 60_000;          // 1 minute
    private static final double F_BLIND_RANGE = 20.0;
    private static final int  F_BLIND_TICKS = 80;             // 4s
    // F - Pull (shift+F)
    private static final long F_PULL_COOLDOWN_MS = 85_000;    // 1 min 25 s
    private static final int  F_PULL_TICKS = 140;             // 7s
    private static final double F_PULL_RANGE = 30.0;
    private static final double F_PULL_POWER = 0.45;          // pull speed per tick
    private static final double F_PULL_STOP_DISTANCE = 1.5;   // stops dragging when this close

    private static final long D_COOLDOWN_MS = 30_000;
    private static final double D_DASH_POWER = 2.3;           // was 1.5
    // D - Shove (shift+F)
    private static final long D_SHOVE_COOLDOWN_MS = 15_000;
    private static final double D_SHOVE_RANGE = 8.0;
    private static final double D_SHOVE_DAMAGE = 2.0;         // 1 heart, ignores armor/Protection
    private static final double D_SHOVE_POWER = 1.8;

    private static final long B_COOLDOWN_MS = 25_000;
    private static final double B_RADIUS = 5.0;
    private static final double B_DAMAGE = 5.0;               // 2.5 hearts

    // B - Lava Chicken (shift+F)
    private static final long B_LAVA_COOLDOWN_MS = 95_000;    // 1 min 35 s
    private static final int  B_LAVA_SECONDS = 15;
    private static final double B_LAVA_DAMAGE = 1.0;          // 0.5 hearts per second
    private static final double B_LAVA_RADIUS = 6.0;
    private static final boolean B_LAVA_HURTS_SELF = false;   // true = the B player takes the damage instead of nearby enemies
    private static final String B_LAVA_DEFAULT_SOUND = "minecraft:music_disc.pigstep";

    private static final long A_COOLDOWN_MS = 30_000;
    private static final double A_BLINK_DISTANCE = 5.0;

    private static final long S_COOLDOWN_MS = 15_000;
    private static final double S_RANGE = 40.0;               // laser length in blocks
    private static final double S_LASER_LOW = 2.0;            // 1 heart
    private static final double S_LASER_HIGH = 5.0;           // 2.5 hearts
    private static final double S_LASER_HIGH_CHANCE = 0.5;    // luck roll for the big hit

    private static final long C_COOLDOWN_MS = 30_000;
    private static final long C_DURATION_MS = 10_000;
    private static final double C_SCALE = 0.5;
    // =====================================

    private final JavaPlugin plugin;
    private final RankManager ranks;
    private final InvisManager invis;
    private final Map<UUID, Long> lastUsed = new HashMap<>();
    private final Map<UUID, Long> shrunkUntil = new HashMap<>();
    private final Map<UUID, Long> shoveReadyAt = new HashMap<>();
    private final Map<UUID, Long> lavaReadyAt = new HashMap<>();
    private final Map<UUID, BukkitTask> lavaTasks = new HashMap<>();
    private final Map<UUID, Key> lavaSounds = new HashMap<>();
    private final Map<UUID, Long> pullReadyAt = new HashMap<>();
    private final Map<UUID, BukkitTask> pullTasks = new HashMap<>();

    /** Set only while the laser is applying its true damage (see onLaserDamage). */
    private Player laserSource = null;
    private double laserAmount = 0;

    /** True while an ability is dealing damage, so passives (Bloodlust, Overdrive...) ignore it. */
    private boolean dealingAbilityDamage = false;

    public ActiveAbilities(JavaPlugin plugin, RankManager ranks, InvisManager invis) {
        this.plugin = plugin;
        this.ranks = ranks;
        this.invis = invis;
    }

    public boolean isDealingAbilityDamage() {
        return dealingAbilityDamage;
    }

    @EventHandler
    public void onSwap(PlayerSwapHandItemsEvent event) {
        Player p = event.getPlayer();
        Rank rank = ranks.get(p);
        if (rank == Rank.NONE) return; // unranked players swap hands normally
        // The swap is NOT cancelled, so F still moves the item to your offhand
        if (rank == Rank.F && p.isSneaking()) {
            pull(p);          // F: shift+F = Pull
        } else if (rank == Rank.B && p.isSneaking()) {
            lavaChicken(p);   // B: shift+F = Lava Chicken
        } else if (rank == Rank.D && p.isSneaking()) {
            shove(p);         // D: shift+F = Shove
        } else {
            use(p);           // everyone else (and F/B/D on plain F) = normal active ability
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        lastUsed.remove(event.getPlayer().getUniqueId());
        unshrink(event.getPlayer());
        stopLava(event.getPlayer());
        stopPull(event.getPlayer());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        unshrink(event.getEntity());
        stopLava(event.getEntity());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        // Safety net: if the server crashed mid-shrink, a C-tier player could be stuck small
        Player p = event.getPlayer();
        AttributeInstance scale = p.getAttribute(Attribute.SCALE);
        if (ranks.get(p) == Rank.C && scale != null && scale.getBaseValue() != 1.0) {
            scale.setBaseValue(1.0);
        }
    }

    public void use(Player p) {
        Rank rank = ranks.get(p);
        if (rank == Rank.NONE) {
            p.sendMessage(Component.text("Rank ? has no abilities.", NamedTextColor.RED));
            return;
        }

        long now = System.currentTimeMillis();
        long cooldown = cooldownFor(rank);
        long last = lastUsed.getOrDefault(p.getUniqueId(), 0L);
        if (now - last < cooldown) {
            long secs = (cooldown - (now - last) + 999) / 1000;
            p.sendActionBar(Component.text(rank.activeName() + " recharging: " + secs + "s", NamedTextColor.RED));
            return;
        }

        boolean used = switch (rank) {
            case NONE -> false;
            case F -> blind(p);
            case D -> dash(p);
            case C -> shrink(p);
            case B -> shockwave(p);
            case A -> blink(p);
            case S -> laser(p);
        };

        if (used) {
            lastUsed.put(p.getUniqueId(), now);
            p.sendActionBar(Component.text(rank.activeName().toUpperCase() + "!", rank.color()));
        }
    }

    private long cooldownFor(Rank rank) {
        return switch (rank) {
            case NONE -> 0L;
            case F -> F_COOLDOWN_MS;
            case D -> D_COOLDOWN_MS;
            case C -> C_COOLDOWN_MS;
            case B -> B_COOLDOWN_MS;
            case A -> A_COOLDOWN_MS;
            case S -> S_COOLDOWN_MS;
        };
    }

    // ---------- F: Blind ----------
    private boolean blind(Player p) {
        Location eye = p.getEyeLocation();
        RayTraceResult res = p.getWorld().rayTraceEntities(eye, eye.getDirection(), F_BLIND_RANGE, 0.6,
                e -> e instanceof LivingEntity le && !e.equals(p) && valid(le));
        if (res == null || !(res.getHitEntity() instanceof LivingEntity target)) {
            p.sendActionBar(Component.text("No target in sight", NamedTextColor.RED));
            return false;
        }
        // Blindness fades out in its last second, so give it extra time and remove it by hand at 4s
        target.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, F_BLIND_TICKS + 60, 0, false, false, false));
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (target.isValid()) target.removePotionEffect(PotionEffectType.BLINDNESS);
        }, F_BLIND_TICKS);

        target.getWorld().spawnParticle(Particle.SQUID_INK, target.getLocation().add(0, 1.6, 0), 25, 0.3, 0.3, 0.3, 0.02);
        target.getWorld().playSound(target.getLocation(), Sound.ENTITY_SQUID_SQUIRT, 1f, 0.8f);
        if (target instanceof Player tp) tp.sendActionBar(Component.text("You were blinded!", NamedTextColor.DARK_GRAY));
        return true;
    }

    // ---------- D: Shove (shift+F) ----------
    private void shove(Player p) {
        UUID id = p.getUniqueId();
        long now = System.currentTimeMillis();
        long readyAt = shoveReadyAt.getOrDefault(id, 0L);
        if (now < readyAt) {
            p.sendActionBar(Component.text("Shove recharging: " + ((readyAt - now + 999) / 1000) + "s", NamedTextColor.RED));
            return;
        }
        Location eye = p.getEyeLocation();
        RayTraceResult res = p.getWorld().rayTraceEntities(eye, eye.getDirection(), D_SHOVE_RANGE, 0.6,
                e -> e instanceof LivingEntity le && !e.equals(p) && valid(le));
        if (res == null || !(res.getHitEntity() instanceof LivingEntity target)) {
            p.sendActionBar(Component.text("No target in sight", NamedTextColor.RED));
            return;
        }
        shoveReadyAt.put(id, now + D_SHOVE_COOLDOWN_MS);

        trueHurt(target, D_SHOVE_DAMAGE, p);
        Vector push = target.getLocation().toVector().subtract(p.getLocation().toVector());
        push.setY(0);
        if (push.lengthSquared() < 0.01) push = p.getLocation().getDirection().setY(0);
        push.normalize().multiply(D_SHOVE_POWER).setY(0.5);
        target.setVelocity(push);

        target.getWorld().spawnParticle(Particle.CLOUD, target.getLocation().add(0, 1, 0), 20, 0.3, 0.4, 0.3, 0.08);
        target.getWorld().playSound(target.getLocation(), Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 1f, 0.8f);
        p.sendActionBar(Component.text("SHOVE!", NamedTextColor.GREEN));
    }

    /** Used when a rank changes: stop any running ability effects. */
    public void resetState(Player p) {
        unshrink(p);
        stopLava(p);
        stopPull(p);
    }

    /** Plugin shutting down: put everyone back to normal. */
    public void shutdown() {
        for (Player p : new ArrayList<>(plugin.getServer().getOnlinePlayers())) {
            unshrink(p);
            stopLava(p);
            stopPull(p);
        }
    }

    // ---------- F: Pull (shift+F) ----------
    private void pull(Player p) {
        UUID id = p.getUniqueId();
        long now = System.currentTimeMillis();
        if (pullTasks.containsKey(id)) return;
        long readyAt = pullReadyAt.getOrDefault(id, 0L);
        if (now < readyAt) {
            p.sendActionBar(Component.text("Pull recharging: " + ((readyAt - now + 999) / 1000) + "s", NamedTextColor.RED));
            return;
        }
        Location eye = p.getEyeLocation();
        RayTraceResult res = p.getWorld().rayTraceEntities(eye, eye.getDirection(), F_PULL_RANGE, 0.6,
                e -> e instanceof LivingEntity le && !e.equals(p) && valid(le));
        if (res == null || !(res.getHitEntity() instanceof LivingEntity target)) {
            p.sendActionBar(Component.text("No target in sight", NamedTextColor.RED));
            return;
        }
        pullReadyAt.put(id, now + F_PULL_COOLDOWN_MS);
        p.sendActionBar(Component.text("PULL!", NamedTextColor.GRAY));
        if (target instanceof Player tp) tp.sendActionBar(Component.text("You are being pulled!", NamedTextColor.GRAY));
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_FISHING_BOBBER_RETRIEVE, 1f, 0.7f);

        BukkitTask task = plugin.getServer().getScheduler().runTaskTimer(plugin, new Runnable() {
            int ticks = 0;

            @Override
            public void run() {
                if (!p.isOnline() || p.isDead() || !target.isValid() || target.isDead()
                        || !target.getWorld().equals(p.getWorld()) || ticks >= F_PULL_TICKS) {
                    stopPull(p);
                    return;
                }
                ticks++;
                Vector dir = p.getLocation().add(0, 0.5, 0).toVector().subtract(target.getLocation().toVector());
                double dist = dir.length();
                if (dist > F_PULL_STOP_DISTANCE) {
                    dir.normalize().multiply(Math.min(F_PULL_POWER, dist / 2));
                    if (dir.getY() < 0.1 && target.isOnGround()) dir.setY(0.1); // small hop so they slide instead of snagging
                    target.setVelocity(dir);
                }
                if (ticks % 4 == 0) {
                    target.getWorld().spawnParticle(Particle.CRIT, target.getLocation().add(0, 1, 0), 4, 0.25, 0.4, 0.25, 0.02);
                }
            }
        }, 1L, 1L);
        pullTasks.put(id, task);
    }

    /** Stops an active Pull. Safe to call any time. */
    public void stopPull(Player p) {
        BukkitTask task = pullTasks.remove(p.getUniqueId());
        if (task != null) task.cancel();
    }

    // ---------- B: Lava Chicken (shift+F) ----------
    private void lavaChicken(Player p) {
        UUID id = p.getUniqueId();
        long now = System.currentTimeMillis();
        if (lavaTasks.containsKey(id)) return;
        long readyAt = lavaReadyAt.getOrDefault(id, 0L);
        if (now < readyAt) {
            long secs = (readyAt - now + 999) / 1000;
            p.sendActionBar(Component.text("Lava Chicken recharging: " + secs + "s", NamedTextColor.RED));
            return;
        }
        lavaReadyAt.put(id, now + B_LAVA_COOLDOWN_MS);

        // The song: set lava-chicken.sound in config.yml to a custom sound from your resource pack
        Key soundKey = Key.key(plugin.getConfig().getString("lava-chicken.sound", B_LAVA_DEFAULT_SOUND));
        lavaSounds.put(id, soundKey);
        p.getWorld().playSound(net.kyori.adventure.sound.Sound.sound(soundKey,
                net.kyori.adventure.sound.Sound.Source.RECORD, 2f, 1f), p);
        p.sendActionBar(Component.text("LAVA CHICKEN!", NamedTextColor.GOLD));

        BukkitTask task = plugin.getServer().getScheduler().runTaskTimer(plugin, new Runnable() {
            int seconds = 0;

            @Override
            public void run() {
                if (!p.isOnline() || p.isDead() || seconds >= B_LAVA_SECONDS) {
                    stopLava(p);
                    return;
                }
                Location loc = p.getLocation().add(0, 1, 0);
                p.getWorld().spawnParticle(Particle.LAVA, loc, 12, B_LAVA_RADIUS / 3, 0.5, B_LAVA_RADIUS / 3);
                p.getWorld().spawnParticle(Particle.FLAME, loc, 25, B_LAVA_RADIUS / 3, 0.4, B_LAVA_RADIUS / 3, 0.02);

                if (B_LAVA_HURTS_SELF) {
                    hurt(p, B_LAVA_DAMAGE, p);
                } else {
                    for (Entity e : p.getNearbyEntities(B_LAVA_RADIUS, B_LAVA_RADIUS, B_LAVA_RADIUS)) {
                        if (e instanceof LivingEntity target && valid(target)) {
                            target.setNoDamageTicks(0);
                            hurt(target, B_LAVA_DAMAGE, p);
                        }
                    }
                }
                seconds++;
            }
        }, 0L, 20L);
        lavaTasks.put(id, task);
    }

    /** Stops Lava Chicken (task + song). Safe to call any time. */
    public void stopLava(Player p) {
        UUID id = p.getUniqueId();
        BukkitTask task = lavaTasks.remove(id);
        if (task != null) task.cancel();
        Key key = lavaSounds.remove(id);
        if (key != null && task != null && p.isOnline()) {
            p.getWorld().stopSound(SoundStop.named(key));
        }
    }

    // ---------- D: Dash ----------
    private boolean dash(Player p) {
        Vector v = p.getLocation().getDirection();
        v.setY(Math.max(v.getY() * 0.4, 0.25));
        v.normalize().multiply(D_DASH_POWER);
        p.setVelocity(v);
        p.setFallDistance(0);
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_FLAP, 1f, 1.2f);
        p.getWorld().spawnParticle(Particle.CLOUD, p.getLocation().add(0, 0.5, 0), 20, 0.3, 0.2, 0.3, 0.05);
        return true;
    }

    // ---------- B: Shockwave ----------
    private boolean shockwave(Player p) {
        int hit = 0;
        for (Entity e : p.getNearbyEntities(B_RADIUS, 3, B_RADIUS)) {
            if (!(e instanceof LivingEntity target) || !valid(target)) continue;

            hurt(target, B_DAMAGE, p);

            Vector push = target.getLocation().toVector().subtract(p.getLocation().toVector());
            push.setY(0);
            if (push.lengthSquared() < 0.01) push = new Vector(0, 0, 1);
            push.normalize().multiply(1.4).setY(0.5);
            target.setVelocity(push);
            hit++;
        }
        if (hit == 0) {
            p.sendActionBar(Component.text("No enemies nearby", NamedTextColor.RED));
            return false;
        }
        Location loc = p.getLocation().add(0, 0.3, 0);
        p.getWorld().spawnParticle(Particle.EXPLOSION, loc, 1);
        p.getWorld().spawnParticle(Particle.CLOUD, loc, 60, B_RADIUS / 2, 0.2, B_RADIUS / 2, 0.1);
        p.getWorld().playSound(loc, Sound.ENTITY_GENERIC_EXPLODE, 1f, 1.2f);
        return true;
    }

    // ---------- A: Blink ----------
    private boolean blink(Player p) {
        Location eye = p.getEyeLocation();
        Vector dir = eye.getDirection();
        RayTraceResult res = p.rayTraceBlocks(A_BLINK_DISTANCE);
        double dist = res == null
                ? A_BLINK_DISTANCE
                : Math.max(0, eye.toVector().distance(res.getHitPosition()) - 0.6);

        Location dest = null;
        for (double d = dist; d >= 1.0; d -= 0.5) {
            Location c = p.getLocation().add(dir.clone().multiply(d));
            if (c.getBlock().isPassable() && c.clone().add(0, 1, 0).getBlock().isPassable()) {
                dest = c;
                break;
            }
        }
        if (dest == null) {
            p.sendActionBar(Component.text("Blocked!", NamedTextColor.RED));
            return false;
        }

        Location from = p.getLocation().add(0, 1, 0);
        p.getWorld().spawnParticle(Particle.PORTAL, from, 40, 0.3, 0.5, 0.3, 0.5);
        p.teleport(dest);
        p.setFallDistance(0);
        p.getWorld().spawnParticle(Particle.REVERSE_PORTAL, dest.clone().add(0, 1, 0), 40, 0.3, 0.5, 0.3, 0.1);
        p.getWorld().playSound(dest, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 1f);
        return true;
    }

    // ---------- S: Laser Cannon ----------
    private boolean laser(Player p) {
        Location eye = p.getEyeLocation();
        Vector dir = eye.getDirection().normalize();
        World world = p.getWorld();

        RayTraceResult res = world.rayTrace(eye, dir, S_RANGE, FluidCollisionMode.NEVER, true, 0.3,
                e -> e instanceof LivingEntity le && !e.equals(p) && valid(le));

        double length = S_RANGE;
        Vector hitPos = eye.toVector().add(dir.clone().multiply(S_RANGE));
        LivingEntity target = null;
        if (res != null) {
            hitPos = res.getHitPosition();
            length = eye.toVector().distance(hitPos);
            if (res.getHitEntity() instanceof LivingEntity le) target = le;
        }

        // Beam starts just in front of / below the eyes so it doesn't blind the shooter
        Location start = eye.clone().add(dir.clone().multiply(1.0)).subtract(0, 0.15, 0);
        Particle.DustOptions core = new Particle.DustOptions(Color.fromRGB(255, 0, 0), 1.6f);
        Particle.DustOptions glow = new Particle.DustOptions(Color.fromRGB(255, 120, 120), 0.9f);
        int steps = (int) (length / 0.25);
        for (int i = 0; i < steps; i++) {
            Location point = start.clone().add(dir.clone().multiply(i * 0.25));
            world.spawnParticle(Particle.DUST, point, 1, 0, 0, 0, 0, core, true);
            world.spawnParticle(Particle.DUST, point, 1, 0.06, 0.06, 0.06, 0, glow, true);
            if (i % 4 == 0) world.spawnParticle(Particle.END_ROD, point, 1, 0.02, 0.02, 0.02, 0.0, null, true); // shine
        }

        // Laser sound
        world.playSound(p.getLocation(), Sound.ENTITY_GUARDIAN_ATTACK, 1.5f, 2.0f);
        world.playSound(p.getLocation(), Sound.ENTITY_ARROW_SHOOT, 1.2f, 0.6f);
        world.playSound(p.getLocation(), Sound.BLOCK_BEACON_DEACTIVATE, 1.0f, 2.0f);

        // "Bomb" at the end of the beam (visual + sound only, no block damage)
        Location end = hitPos.toLocation(world);
        world.spawnParticle(Particle.EXPLOSION, end, 2, 0.2, 0.2, 0.2, 0, null, true);
        world.spawnParticle(Particle.FLAME, end, 25, 0.4, 0.4, 0.4, 0.08, null, true);
        world.playSound(end, Sound.ENTITY_GENERIC_EXPLODE, 1.5f, 1.2f);

        if (target != null) {
            boolean big = ThreadLocalRandom.current().nextDouble() < S_LASER_HIGH_CHANCE;
            double dmg = big ? S_LASER_HIGH : S_LASER_LOW;
            trueHurt(target, dmg, p);
            // next tick, so it isn't overwritten by the generic "LASER CANNON!" bar
            plugin.getServer().getScheduler().runTask(plugin, () ->
                    p.sendActionBar(Component.text(big ? "LASER! 2.5 hearts" : "LASER! 1 heart",
                            big ? NamedTextColor.RED : NamedTextColor.GOLD)));
        }
        return true;
    }

    /** Laser damage ignores armor, Protection and Resistance so it is always the rolled amount. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onLaserDamage(EntityDamageByEntityEvent e) {
        if (laserSource == null || !laserSource.equals(e.getDamager())) return;
        boolean blocked = e.isApplicable(DamageModifier.BLOCKING) && e.getDamage(DamageModifier.BLOCKING) != 0;
        e.setDamage(DamageModifier.BASE, laserAmount);
        for (DamageModifier m : DamageModifier.values()) {
            if (m == DamageModifier.BASE || m == DamageModifier.ABSORPTION) continue;
            if (!e.isApplicable(m)) continue;
            e.setDamage(m, 0);
        }
        // a raised shield still stops the beam
        if (blocked) e.setDamage(DamageModifier.BLOCKING, -laserAmount);
    }

    private void trueHurt(LivingEntity target, double amount, Player source) {
        dealingAbilityDamage = true;
        laserSource = source;
        laserAmount = amount;
        try {
            target.setNoDamageTicks(0); // don't let a recent hit eat the laser damage
            target.damage(amount, source);
        } finally {
            dealingAbilityDamage = false;
            laserSource = null;
            laserAmount = 0;
        }
    }

    // ---------- C: Shrink ----------
    private boolean shrink(Player p) {
        AttributeInstance scale = p.getAttribute(Attribute.SCALE);
        if (scale == null) {
            p.sendActionBar(Component.text("Shrink isn't supported on this server version", NamedTextColor.RED));
            return false;
        }
        UUID id = p.getUniqueId();
        long until = System.currentTimeMillis() + C_DURATION_MS;
        shrunkUntil.put(id, until);

        scale.setBaseValue(C_SCALE);
        p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, (int) (C_DURATION_MS / 50), 0));
        p.getWorld().spawnParticle(Particle.POOF, p.getLocation().add(0, 0.5, 0), 20, 0.3, 0.3, 0.3, 0.05);
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 0.8f, 2f);

        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            Long current = shrunkUntil.get(id);
            if (current != null && current == until) unshrink(p);
        }, C_DURATION_MS / 50);
        return true;
    }

    /** Returns a shrunk player to normal size. Safe to call any time. */
    public void unshrink(Player p) {
        shrunkUntil.remove(p.getUniqueId());
        AttributeInstance scale = p.getAttribute(Attribute.SCALE);
        if (scale != null && scale.getBaseValue() == C_SCALE) {
            scale.setBaseValue(1.0);
            if (p.isOnline()) {
                p.getWorld().spawnParticle(Particle.POOF, p.getLocation().add(0, 1, 0), 20, 0.3, 0.5, 0.3, 0.05);
            }
        }
    }

    // ---------- Helpers ----------

    private boolean valid(LivingEntity e) {
        if (e instanceof ArmorStand) return false;
        if (e instanceof AbstractVillager) return false; // villagers & wandering traders are never hurt by powers
        if (e instanceof Player op) {
            GameMode gm = op.getGameMode();
            return gm != GameMode.SPECTATOR && gm != GameMode.CREATIVE;
        }
        return true;
    }

    private void hurt(LivingEntity target, double amount, Player source) {
        dealingAbilityDamage = true;
        try {
            target.damage(amount, source);
        } finally {
            dealingAbilityDamage = false;
        }
    }
}
