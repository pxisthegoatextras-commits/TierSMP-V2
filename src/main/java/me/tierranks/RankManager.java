package me.tierranks;

import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Stores every player's rank in plugins/TierRanks/ranks.yml (so updating the plugin jar never
 * loses ranks, and offline players can be listed in the menu). The rank is also mirrored into
 * the player's persistent data as a backup, and old PDC-only ranks are imported on first join.
 */
public class RankManager {

    public static final double DEFAULT_MAX_HEALTH = 20.0;
    public static final double A_MAX_HEALTH = 24.0; // 12 hearts

    private final JavaPlugin plugin;
    private final NamespacedKey key;
    private final File file;
    private final Map<UUID, Rank> ranks = new HashMap<>();
    private final Map<UUID, String> names = new HashMap<>();

    public RankManager(JavaPlugin plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "tier_rank");
        this.file = new File(plugin.getDataFolder(), "ranks.yml");
        load();
    }

    // ---------- storage ----------

    private void load() {
        if (!file.exists()) return;
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection sec = yml.getConfigurationSection("players");
        if (sec == null) return;
        for (String k : sec.getKeys(false)) {
            try {
                UUID id = UUID.fromString(k);
                Rank r = Rank.fromString(sec.getString(k + ".rank"));
                if (r != null) ranks.put(id, r);
                String n = sec.getString(k + ".name");
                if (n != null) names.put(id, n);
            } catch (IllegalArgumentException ignored) {
                // bad uuid line, skip it
            }
        }
        plugin.getLogger().info("Loaded " + ranks.size() + " saved ranks from ranks.yml");
    }

    public synchronized void save() {
        YamlConfiguration yml = new YamlConfiguration();
        Set<UUID> ids = new HashSet<>(ranks.keySet());
        ids.addAll(names.keySet());
        for (UUID id : ids) {
            String base = "players." + id;
            Rank r = ranks.get(id);
            if (r != null) yml.set(base + ".rank", r.name());
            String n = names.get(id);
            if (n != null) yml.set(base + ".name", n);
        }
        try {
            plugin.getDataFolder().mkdirs();
            File tmp = new File(plugin.getDataFolder(), "ranks.yml.tmp");
            yml.save(tmp);
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            plugin.getLogger().severe("Could not save ranks.yml: " + e.getMessage());
        }
    }

    /** Call when a player joins: imports an old PDC rank once, keeps the backup in sync. */
    public void onJoin(Player p) {
        UUID id = p.getUniqueId();
        boolean dirty = false;

        if (!names.containsKey(id)) {
            // first time this storage has seen them: import a rank saved by an older version
            String old = p.getPersistentDataContainer().get(key, PersistentDataType.STRING);
            Rank r = Rank.fromString(old);
            if (r != null && !ranks.containsKey(id)) ranks.put(id, r);
            dirty = true;
        }
        if (!p.getName().equals(names.get(id))) {
            names.put(id, p.getName());
            dirty = true;
        }

        Rank current = ranks.get(id);
        if (current != null) p.getPersistentDataContainer().set(key, PersistentDataType.STRING, current.name());
        if (dirty) save();
    }

    // ---------- API ----------

    /** @return the player's rank; players with no stored rank are "?" (Rank.NONE) */
    public Rank get(UUID id) {
        return ranks.getOrDefault(id, Rank.NONE);
    }

    public Rank get(Player player) {
        return get(player.getUniqueId());
    }

    public void set(OfflinePlayer target, Rank rank) {
        UUID id = target.getUniqueId();
        ranks.put(id, rank);
        if (target.getName() != null) names.put(id, target.getName());
        Player online = target.getPlayer();
        if (online != null) online.getPersistentDataContainer().set(key, PersistentDataType.STRING, rank.name());
        save();
    }

    public void clear(OfflinePlayer target) {
        UUID id = target.getUniqueId();
        ranks.remove(id);
        if (target.getName() != null) names.put(id, target.getName());
        Player online = target.getPlayer();
        if (online != null) online.getPersistentDataContainer().remove(key);
        save();
    }

    /** Every uuid we have a rank or a name for (used by the /tier menu). */
    public Set<UUID> knownIds() {
        Set<UUID> ids = new HashSet<>(ranks.keySet());
        ids.addAll(names.keySet());
        return ids;
    }

    public String savedName(UUID id) {
        return names.get(id);
    }

    /** Applies rank-based max health (A-tier = 12 hearts). Safe to call any time. */
    public void applyStats(Player player) {
        AttributeInstance hp = player.getAttribute(Attribute.MAX_HEALTH);
        if (hp == null) return;
        if (get(player) == Rank.A) {
            hp.setBaseValue(A_MAX_HEALTH);
        } else if (hp.getBaseValue() == A_MAX_HEALTH) {
            hp.setBaseValue(DEFAULT_MAX_HEALTH);
            if (player.getHealth() > DEFAULT_MAX_HEALTH) player.setHealth(DEFAULT_MAX_HEALTH);
        }
    }
}
