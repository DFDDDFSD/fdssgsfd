package ru.vanilika.chat;

import io.papermc.paper.chat.ChatRenderer;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class VanilikaChat extends JavaPlugin implements Listener, org.bukkit.command.TabExecutor {
    private static final MiniMessage MM = MiniMessage.miniMessage();

    private final Map<UUID, Long> lastGlobal = new HashMap<>();
    private final Map<UUID, UUID> lastPm = new HashMap<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getServer().getPluginManager().registerEvents(this, this);
        for (String c : new String[]{"g", "msg", "r", "vchat"}) {
            var pc = getCommand(c);
            if (pc != null) {
                pc.setExecutor(this);
                pc.setTabCompleter(this);
            }
        }
        getLogger().info("VanilikaChat включён: радиус " + getConfig().getDouble("radius", 150) + " блоков, ! - всем.");
    }

    private Component msg(String key, String... replace) {
        String text = getConfig().getString("messages." + key, "");
        for (int i = 0; i + 1 < replace.length; i += 2) text = text.replace(replace[i], replace[i + 1]);
        return MM.deserialize(text);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        lastGlobal.remove(event.getPlayer().getUniqueId());
        lastPm.remove(event.getPlayer().getUniqueId());
    }

    // HIGHEST: после того, как VanilikaRanks (HIGH) задал формат с рангом. Мы его только оборачиваем.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        Player sender = event.getPlayer();
        String plain = PlainTextComponentSerializer.plainText().serialize(event.message());
        String prefix = getConfig().getString("global-prefix", "!");
        boolean global = !prefix.isEmpty() && plain.startsWith(prefix);

        if (global) {
            String text = plain.substring(prefix.length()).stripLeading();
            if (!sender.hasPermission("vanilikachat.global")) {
                event.setCancelled(true);
                sender.sendMessage(msg("no-permission"));
                return;
            }
            if (text.isEmpty()) {
                event.setCancelled(true);
                sender.sendMessage(msg("empty-global"));
                return;
            }
            long cooldown = getConfig().getLong("global-cooldown-seconds", 8) * 1000L;
            long now = System.currentTimeMillis();
            Long last = lastGlobal.get(sender.getUniqueId());
            if (cooldown > 0 && !sender.hasPermission("vanilikachat.bypass") && last != null && now - last < cooldown) {
                event.setCancelled(true);
                sender.sendMessage(msg("cooldown", "{seconds}", String.valueOf(cooldown / 1000)));
                return;
            }
            lastGlobal.put(sender.getUniqueId(), now);
            event.message(Component.text(text));
            String tag = getConfig().getString("global-tag", "");
            if (!tag.isEmpty()) wrap(event, MM.deserialize(tag), null);
            return;
        }

        // локальное сообщение: оставляем зрителей рядом (и консоль, и тех, кто следит)
        double radius = getConfig().getDouble("radius", 150);
        double r2 = radius * radius;
        Location from = sender.getLocation();
        event.viewers().removeIf(viewer -> {
            if (!(viewer instanceof Player p)) return false;
            if (p.equals(sender)) return false;
            if (p.hasPermission("vanilikachat.spy")) return false;
            return !near(from, p.getLocation(), r2);
        });

        boolean alone = true;
        for (Audience viewer : event.viewers()) {
            if (viewer instanceof Player p && !p.equals(sender) && !p.hasPermission("vanilikachat.spy")) {
                alone = false;
                break;
            }
        }
        if (alone && getConfig().getBoolean("nobody-hint", true) && Bukkit.getOnlinePlayers().size() > 1) {
            Bukkit.getScheduler().runTask(this, () -> sender.sendMessage(msg("nobody")));
        }

        // для издалека видящих (spy) ставим метку
        wrap(event, null, new Object[]{from, r2});
    }

    private static boolean near(Location a, Location b, double r2) {
        if (a.getWorld() == null || b.getWorld() == null || !a.getWorld().equals(b.getWorld())) return false;
        return a.distanceSquared(b) <= r2;
    }

    /** Оборачивает уже заданный формат (например с рангом) меткой. tag - метка для глобальных, spy - данные для метки SPY. */
    private void wrap(AsyncChatEvent event, Component tag, Object[] spy) {
        ChatRenderer inner = event.renderer();
        Component spyTag = MM.deserialize(getConfig().getString("spy-tag", ""));
        event.renderer((source, name, message, viewer) -> {
            Component rendered = inner.render(source, name, message, viewer);
            if (tag != null) return tag.append(rendered);
            if (spy != null && viewer instanceof Player p && !p.equals(source)) {
                Location from = (Location) spy[0];
                double r2 = (Double) spy[1];
                if (!near(from, p.getLocation(), r2)) return spyTag.append(rendered);
            }
            return rendered;
        });
    }

    private void pm(Player from, Player to, String text) {
        var c = getConfig();
        Component plainText = Component.text(text);
        from.sendMessage(MM.deserialize(c.getString("private.to", "{text}").replace("{name}", to.getName()).replace("{text}", "<text>"),
                net.kyori.adventure.text.minimessage.tag.resolver.Placeholder.component("text", plainText)));
        to.sendMessage(MM.deserialize(c.getString("private.from", "{text}").replace("{name}", from.getName()).replace("{text}", "<text>"),
                net.kyori.adventure.text.minimessage.tag.resolver.Placeholder.component("text", plainText)));
        if (c.getBoolean("private.sound", true)) to.playSound(to.getLocation(), "minecraft:entity.experience_orb.pickup", 0.6f, 1.4f);
        lastPm.put(from.getUniqueId(), to.getUniqueId());
        lastPm.put(to.getUniqueId(), from.getUniqueId());
        for (Player spy : Bukkit.getOnlinePlayers()) {
            if (spy.equals(from) || spy.equals(to) || !spy.hasPermission("vanilikachat.spy")) continue;
            spy.sendMessage(MM.deserialize(c.getString("private.spy", "{text}").replace("{from}", from.getName()).replace("{to}", to.getName()).replace("{text}", "<text>"),
                    net.kyori.adventure.text.minimessage.tag.resolver.Placeholder.component("text", plainText)));
        }
    }

    @Override
    public java.util.List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (command.getName().equalsIgnoreCase("msg") && args.length == 1) {
            return Bukkit.getOnlinePlayers().stream().map(Player::getName).filter(n -> n.toLowerCase().startsWith(args[0].toLowerCase())).toList();
        }
        return java.util.List.of();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String cn = command.getName().toLowerCase();
        if (cn.equals("msg") || cn.equals("r")) {
            if (!(sender instanceof Player p)) {
                sender.sendMessage("Только для игроков.");
                return true;
            }
            Player target;
            String text;
            if (cn.equals("msg")) {
                if (args.length < 2) {
                    p.sendMessage(msg("msg-usage"));
                    return true;
                }
                target = Bukkit.getPlayerExact(args[0]);
                text = String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length));
            } else {
                UUID id = lastPm.get(p.getUniqueId());
                target = id == null ? null : Bukkit.getPlayer(id);
                if (id == null) {
                    p.sendMessage(msg("nobody-reply"));
                    return true;
                }
                if (args.length == 0) {
                    p.sendMessage(msg("msg-usage"));
                    return true;
                }
                text = String.join(" ", args);
            }
            if (target == null) {
                p.sendMessage(msg("no-player"));
                return true;
            }
            if (target.equals(p)) {
                p.sendMessage(msg("self"));
                return true;
            }
            pm(p, target, text);
            return true;
        }
        if (command.getName().equalsIgnoreCase("g")) {
            if (!(sender instanceof Player p)) {
                sender.sendMessage("Только для игроков.");
                return true;
            }
            if (args.length == 0) {
                p.sendMessage(msg("empty-global"));
                return true;
            }
            p.chat(getConfig().getString("global-prefix", "!") + String.join(" ", args));
            return true;
        }
        if (!sender.hasPermission("vanilikachat.admin")) {
            sender.sendMessage(MM.deserialize("<red>Нет прав."));
            return true;
        }
        reloadConfig();
        sender.sendMessage(MM.deserialize("<green>VanilikaChat: настройки перезагружены."));
        return true;
    }
}
