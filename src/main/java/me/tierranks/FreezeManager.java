package me.tierranks;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Freezes a player: can't move, attack, or place/break, the screen goes fully black and they hear
 * beeping. A frozen player CAN still eat golden apples and drink/throw health potions.
 * Used by S-tier's shield-stun finisher.
 */
public class FreezeManager implements Listener {

    private final JavaPlugin plugin;
    private final Map<UUID, Long> frozenUntil = new HashMap<>();

    public FreezeManager(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public boolean isFrozen(Player p) {
        Long until = frozenUntil.get(p.getUniqueId());
        return until != null && System.currentTimeMillis() < until;
    }

    public void freeze(Player victim, int ticks) {
        UUID id = victim.getUniqueId();
        frozenUntil.put(id, System.currentTimeMillis() + ticks * 50L);

        applyBlackout(victim, ticks);
        victim.setVelocity(new Vector(0, 0, 0));
        victim.sendActionBar(Component.text("YOU ARE FROZEN", NamedTextColor.RED));

        // Beeping: every 0.5s, then rapid beeps for the final second. Also keeps the screen black.
        new BukkitRunnable() {
            int elapsed = 0;

            @Override
            public void run() {
                if (!victim.isOnline() || !isFrozen(victim)) {
                    endBlackout(victim);
                    cancel();
                    return;
                }
                boolean finalSecond = elapsed >= ticks - 20;
                if (elapsed % 10 == 0 || finalSecond) {
                    victim.playSound(victim.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1f, 2f);
                }
                // re-apply if a totem pop / something cleared it
                if (!victim.hasPotionEffect(PotionEffectType.BLINDNESS)) {
                    applyBlackout(victim, ticks - elapsed);
                }
                elapsed += 5;
                if (elapsed >= ticks) {
                    frozenUntil.remove(id);
                    endBlackout(victim);
                    cancel();
                }
            }
        }.runTaskTimer(plugin, 0L, 5L);
    }

    /**
     * Blindness only goes fully black while it has more than 1s left (it fades out in the last
     * second), so it is given extra time and removed by hand when the freeze ends.
     */
    private void applyBlackout(Player victim, int ticksLeft) {
        victim.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS,
                Math.max(ticksLeft, 1) + 60, 0, false, false, false));
    }

    private void endBlackout(Player victim) {
        victim.removePotionEffect(PotionEffectType.BLINDNESS);
    }

    /** Plugin shutting down: unfreeze everyone. */
    public void shutdown() {
        for (UUID id : new ArrayList<>(frozenUntil.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) endBlackout(p);
        }
        frozenUntil.clear();
    }

    // ---------- What a frozen player may still use ----------

    private boolean allowedWhileFrozen(ItemStack item) {
        if (item == null) return false;
        Material m = item.getType();
        if (m == Material.GOLDEN_APPLE || m == Material.ENCHANTED_GOLDEN_APPLE) return true;
        if (m == Material.POTION || m == Material.SPLASH_POTION || m == Material.LINGERING_POTION) {
            if (!(item.getItemMeta() instanceof PotionMeta meta)) return false;
            PotionType base = meta.getBasePotionType();
            if (base == PotionType.HEALING || base == PotionType.STRONG_HEALING) return true;
            return meta.hasCustomEffect(PotionEffectType.INSTANT_HEALTH);
        }
        return false;
    }

    // ---------- Freeze enforcement ----------

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (!isFrozen(e.getPlayer())) return;
        Location from = e.getFrom();
        Location to = e.getTo();
        if (to == null) return;
        if (from.getX() == to.getX() && from.getZ() == to.getZ() && to.getY() <= from.getY()) return;

        // Block walking/jumping, but allow falling and looking around
        double y = Math.min(to.getY(), from.getY());
        e.setTo(new Location(from.getWorld(), from.getX(), y, from.getZ(), to.getYaw(), to.getPitch()));
    }

    @EventHandler(ignoreCancelled = true)
    public void onAttack(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Player p && isFrozen(p)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent e) {
        if (!isFrozen(e.getPlayer())) return;

        Action a = e.getAction();
        boolean rightClick = a == Action.RIGHT_CLICK_AIR || a == Action.RIGHT_CLICK_BLOCK;
        if (rightClick && allowedWhileFrozen(e.getItem())) {
            // let them eat / drink / throw, but never open chests or doors with it
            e.setUseInteractedBlock(Event.Result.DENY);
            return;
        }
        e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (isFrozen(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (isFrozen(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        frozenUntil.remove(e.getPlayer().getUniqueId());
        endBlackout(e.getPlayer());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        frozenUntil.remove(e.getEntity().getUniqueId());
        endBlackout(e.getEntity());
    }
}
