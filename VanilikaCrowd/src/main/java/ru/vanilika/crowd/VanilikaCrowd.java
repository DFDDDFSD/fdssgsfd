package ru.vanilika.crowd;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;

public final class VanilikaCrowd extends JavaPlugin implements Listener {
    static final String BRAND = "<gradient:#ffd86f:#ff7eb3><bold>Vanilika</bold></gradient>";

    private Crowd crowd;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        if (!new File(getDataFolder(), "phrases.yml").exists()) saveResource("phrases.yml", false);
        TabSink tab = null;
        if (getServer().getPluginManager().getPlugin("ProtocolLib") != null) {
            try {
                tab = (TabSink) Class.forName("ru.vanilika.crowd.TabPackets").getDeclaredConstructor().newInstance();
                getLogger().info("ProtocolLib подключён: виртуальные игроки будут видны в табе.");
            } catch (Throwable t) {
                getLogger().warning("Таб недоступен, боты только пишут в чат: " + t);
            }
        }
        crowd = new Crowd(this, Brain.load(new File(getDataFolder(), "phrases.yml"), getLogger()), tab);
        getServer().getPluginManager().registerEvents(this, this);
        PluginCommand command = getCommand("crowd");
        if (command != null) {
            CrowdCommand handler = new CrowdCommand(this, crowd);
            command.setExecutor(handler);
            command.setTabCompleter(handler);
        }
        getServer().getScheduler().runTaskTimer(this, crowd::tick, 20L, 20L);
    }

    // ---------- API для других плагинов (VanilikaCourt) ----------

    /** Это ник виртуального игрока (бота)? Проверяется по списку names в конфиге и по тем, кто сейчас «онлайн». */
    public boolean isBot(String name) {
        if (name == null) return false;
        for (String n : getConfig().getStringList("names")) if (n.equalsIgnoreCase(name)) return true;
        if (crowd != null) for (Crowd.Bot b : crowd.bots()) if (b.name.equalsIgnoreCase(name)) return true;
        return false;
    }

    /** Последние сообщения ботов: {время в мс, ник, текст}. */
    public java.util.List<String[]> botLog() {
        return crowd == null ? java.util.List.of() : crowd.log();
    }

    @Override
    public void onDisable() {
        if (crowd != null) crowd.removeAll();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (!p.isOnline()) return;
            crowd.showTo(p);
            crowd.onNewcomer(p);
        }, 40L);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(AsyncChatEvent e) {
        Player p = e.getPlayer();
        String text = PlainTextComponentSerializer.plainText().serialize(e.message());
        Bukkit.getScheduler().runTask(this, () -> crowd.onPlayerChat(p, text));
    }

    static Component mm(String text) {
        return MiniMessage.miniMessage().deserialize(text);
    }

    static void send(CommandSender to, String text) {
        to.sendMessage(mm(BRAND + " <dark_gray>»</dark_gray> <gray>" + text));
    }
}
