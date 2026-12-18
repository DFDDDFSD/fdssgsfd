package ru.vanilika.core;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;

/** Все сообщения в одном стиле Vanilika. */
final class Msg {
    static final String BRAND = "<gradient:#ffd86f:#ff7eb3><bold>Vanilika</bold></gradient>";
    private static final String PREFIX = BRAND + " <dark_gray>»</dark_gray> <gray>";

    private Msg() {}

    static Component mm(String text) {
        return MiniMessage.miniMessage().deserialize(text);
    }

    static void send(CommandSender to, String text) {
        to.sendMessage(mm(PREFIX + text));
    }

    static void broadcast(String text) {
        Bukkit.broadcast(mm(PREFIX + text));
    }

    static String time(int seconds) {
        return String.format("%d:%02d", seconds / 60, seconds % 60);
    }
}
