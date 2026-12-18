package ru.vanilika.core;

import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

public final class VanilikaCore extends JavaPlugin {
    private Cleaner cleaner;
    private GraveManager graves;
    private Optimizer optimizer;
    private Branding branding;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        cleaner = new Cleaner(this);
        graves = new GraveManager(this);
        optimizer = new Optimizer(this);
        branding = new Branding(this);

        getServer().getPluginManager().registerEvents(graves, this);
        getServer().getPluginManager().registerEvents(optimizer, this);
        getServer().getPluginManager().registerEvents(branding, this);

        PluginCommand back = getCommand("vanilresi");
        if (back != null) back.setExecutor(graves);
        PluginCommand main = getCommand("vanilika");
        if (main != null) {
            main.setExecutor(branding);
            main.setTabCompleter(branding);
        }

        // один тик раз в секунду на каждую задачу - почти без нагрузки
        getServer().getScheduler().runTaskTimer(this, cleaner::tick, 20L, 20L);
        getServer().getScheduler().runTaskTimer(this, graves::tick, 25L, 20L);
        getServer().getScheduler().runTaskTimer(this, optimizer::tick, 30L, 20L);
        getServer().getScheduler().runTaskTimer(this, branding::tick, 35L, 100L);

        getLogger().info("VanilikaCore включён. Удачной игры на Vanilika!");
    }

    @Override
    public void onDisable() {
        if (graves != null) graves.shutdown();
        if (optimizer != null) optimizer.shutdown();
        if (cleaner != null) cleaner.shutdown();
    }

    public void reloadAll() {
        reloadConfig();
        cleaner.reload();
        optimizer.reload();
    }

    public Cleaner cleaner() { return cleaner; }
    public GraveManager graves() { return graves; }
}
