package ru.vanilika.captcha;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

public final class VanilikaCaptcha extends JavaPlugin {
    /** Невидимый знак: так ProtocolLib отличает наши сообщения от остальных */
    static final String TAG = "\u200b";
    static final String BRAND = "<gradient:#ffd86f:#ff7eb3><bold>Vanilika</bold></gradient>";

    private Store store;
    private CaptchaManager manager;
    private Hook silencer;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        store = new Store(this);
        store.load();
        manager = new CaptchaManager(this, store);
        getServer().getPluginManager().registerEvents(manager, this);
        PluginCommand command = getCommand("vcaptcha");
        if (command != null) {
            CaptchaCommand handler = new CaptchaCommand(this, store, manager);
            command.setExecutor(handler);
            command.setTabCompleter(handler);
        }
        // скрытие сообщений сервера: нужен ProtocolLib. Без него капча всё равно работает
        if (getConfig().getBoolean("silence-server-messages", true) && getServer().getPluginManager().getPlugin("ProtocolLib") != null) {
            try {
                silencer = (Hook) Class.forName("ru.vanilika.captcha.Silencer")
                        .getConstructor(VanilikaCaptcha.class, CaptchaManager.class).newInstance(this, manager);
                silencer.register();
                getLogger().info("ProtocolLib подключён: сообщения сервера не доходят до игроков, проходящих капчу.");
            } catch (Throwable t) {
                silencer = null;
                getLogger().warning("Не удалось подключить ProtocolLib, сообщения сервера скрыты не будут: " + t);
            }
        }
        getServer().getScheduler().runTaskTimer(this, manager::tick, 20L, 20L);
        getServer().getScheduler().runTaskTimer(this, store::saveIfDirty, 1200L, 1200L);
        // если плагин включили при работающем сервере (/reload), проверяем тех, кто уже онлайн
        getServer().getOnlinePlayers().forEach(manager::begin);
    }

    @Override
    public void onDisable() {
        if (silencer != null) {
            try {
                silencer.unregister();
            } catch (Throwable ignored) {
            }
        }
        if (manager != null) manager.shutdown();
        if (store != null) store.saveIfDirty();
    }

    static Component mm(String text) {
        return MiniMessage.miniMessage().deserialize(text);
    }

    static void send(CommandSender to, String text) {
        to.sendMessage(mm(BRAND + " <dark_gray>»</dark_gray> <gray>" + text));
    }
}
