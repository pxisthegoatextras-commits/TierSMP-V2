package me.tierranks;

import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

public class TierRanksPlugin extends JavaPlugin {

    private RankManager rankManager;
    private TagManager tags;
    private InvisManager invis;
    private ActiveAbilities actives;
    private FreezeManager freeze;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        rankManager = new RankManager(this);          // loads plugins/TierRanks/ranks.yml
        tags = new TagManager(rankManager);
        invis = new InvisManager(this, tags);
        tags.setInvis(invis);
        tags.init();

        actives = new ActiveAbilities(this, rankManager, invis);
        freeze = new FreezeManager(this);
        TierMenu menu = new TierMenu(this, rankManager);

        getServer().getPluginManager().registerEvents(new AbilityListener(rankManager, invis, actives, freeze), this);
        getServer().getPluginManager().registerEvents(freeze, this);
        getServer().getPluginManager().registerEvents(actives, this);
        getServer().getPluginManager().registerEvents(new TagListener(rankManager, tags), this);
        getServer().getPluginManager().registerEvents(menu, this);

        // /ability is a backup for pressing F
        getCommand("ability").setExecutor((sender, cmd, label, args) -> {
            if (sender instanceof Player p) actives.use(p);
            return true;
        });

        RankCommand command = new RankCommand(this, rankManager, invis, actives, tags, menu);
        getCommand("rank").setExecutor(command);
        getCommand("rank").setTabCompleter(command);

        ControlCommand control = new ControlCommand(rankManager, invis);
        getCommand("control").setExecutor(control);
        getCommand("control").setTabCompleter(control);

        invis.startWatchdog();

        // plugin enabled while players are online (e.g. /reload): set them up too
        for (Player p : getServer().getOnlinePlayers()) {
            rankManager.onJoin(p);
            tags.refresh(p);
            rankManager.applyStats(p);
        }

        getLogger().info("TierRanks enabled!");
    }

    @Override
    public void onDisable() {
        if (invis != null) invis.shutdown();
        if (actives != null) actives.shutdown();
        if (freeze != null) freeze.shutdown();
        if (tags != null) tags.shutdown();
        if (rankManager != null) rankManager.save();
        getLogger().info("TierRanks disabled.");
    }
}
