package dev.maceroulette;

import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

public class MaceRoulette extends JavaPlugin {

    private ArenaManager arenaManager;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        arenaManager = new ArenaManager(this);
        MaceCommand cmd = new MaceCommand(this);
        getCommand("mace").setExecutor(cmd);
        getCommand("mace").setTabCompleter(cmd);
        getServer().getPluginManager().registerEvents(new MaceListener(this), this);
        getLogger().info("MaceRoulette включен. Арен загружено: " + arenaManager.all().size());
    }

    @Override
    public void onDisable() {
        if (arenaManager != null) arenaManager.save();
    }

    public FileConfiguration cfg() {
        return getConfig();
    }

    public ArenaManager arenas() {
        return arenaManager;
    }
}
