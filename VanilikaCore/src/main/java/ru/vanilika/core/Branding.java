package ru.vanilika.core;

import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import java.time.Duration;
import java.util.List;
import java.util.Locale;

/** Оформление Vanilika и команда /vanilika. */
final class Branding implements Listener, TabExecutor {
    private final VanilikaCore plugin;

    Branding(VanilikaCore plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        if (!plugin.getConfig().getBoolean("branding.join-message", true)) return;
        Player player = event.getPlayer();
        player.showTitle(Title.title(Msg.mm(Msg.BRAND), Msg.mm("<gray>Добро пожаловать!"),
                Title.Times.times(Duration.ofMillis(500), Duration.ofSeconds(3), Duration.ofSeconds(1))));
        Msg.send(player, "Предметы на земле очищаются каждые несколько минут. Вещи после смерти ждут вас в сундуке.");
    }

    void tick() {
        if (!plugin.getConfig().getBoolean("branding.tab-list", true)) return;
        int online = Bukkit.getOnlinePlayers().size();
        String tps = tps();
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.sendPlayerListHeaderAndFooter(
                    Msg.mm("<newline>   " + Msg.BRAND + "   <newline><gray>Уютное выживание<newline>"),
                    Msg.mm("<newline><gray>Онлайн: <white>" + online + "</white>  TPS: <green>" + tps
                            + "</green>  Пинг: <white>" + player.getPing() + "</white><newline>"
                            + "<gray>Очистка через <yellow>" + Msg.time(plugin.cleaner().secondsLeft())));
        }
    }

    private String tps() {
        return String.format(Locale.US, "%.1f", Math.min(20.0, Bukkit.getTPS()[0]));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String action = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);
        if (!action.equals("status") && !sender.hasPermission("vanilika.admin")) {
            Msg.send(sender, "<red>Недостаточно прав.");
            return true;
        }
        switch (action) {
            case "clear" -> plugin.cleaner().forceSoon();
            case "reload" -> {
                plugin.reloadAll();
                Msg.send(sender, "<green>Настройки перезагружены.");
            }
            default -> status(sender);
        }
        return true;
    }

    private void status(CommandSender sender) {
        Runtime runtime = Runtime.getRuntime();
        long used = (runtime.totalMemory() - runtime.freeMemory()) / 1048576;
        long max = runtime.maxMemory() / 1048576;
        int entities = 0;
        int chunks = 0;
        for (World world : Bukkit.getWorlds()) {
            entities += world.getEntityCount();
            chunks += world.getChunkCount();
        }
        Msg.send(sender, "TPS: <green>" + tps() + "</green> | MSPT: <white>"
                + String.format(Locale.US, "%.1f", Bukkit.getAverageTickTime()));
        Msg.send(sender, "Память: <white>" + used + " / " + max + " МБ");
        Msg.send(sender, "Сущности: <white>" + entities + "</white> | Чанки: <white>" + chunks);
        Msg.send(sender, "Очистка через <yellow>" + Msg.time(plugin.cleaner().secondsLeft()));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length != 1) return List.of();
        List<String> options = sender.hasPermission("vanilika.admin") ? List.of("status", "clear", "reload") : List.of("status");
        return options.stream().filter(o -> o.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
    }
}
