package ru.vanilika.crowd;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class CrowdCommand implements TabExecutor {
    private final VanilikaCrowd plugin;
    private final Crowd crowd;

    CrowdCommand(VanilikaCrowd plugin, Crowd crowd) {
        this.plugin = plugin;
        this.crowd = crowd;
    }

    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        if (!s.hasPermission("vanilikacrowd.admin")) {
            VanilikaCrowd.send(s, "<red>Нет прав.");
            return true;
        }
        String sub = a.length == 0 ? "list" : a[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "list" -> {
                StringBuilder sb = new StringBuilder();
                for (Crowd.Bot b : crowd.bots()) sb.append(sb.length() == 0 ? "" : ", ").append(b.name);
                VanilikaCrowd.send(s, (crowd.enabled() ? "Включено" : "<red>Выключено<gray>") + ". Виртуальные игроки онлайн: <white>"
                        + (sb.length() == 0 ? "никого" : sb));
            }
            case "on" -> {
                crowd.setEnabled(true);
                VanilikaCrowd.send(s, "<green>Включено.");
            }
            case "off" -> {
                crowd.setEnabled(false);
                VanilikaCrowd.send(s, "Выключено, все виртуальные игроки вышли.");
            }
            case "reload" -> {
                plugin.reloadConfig();
                crowd.setBrain(Brain.load(new File(plugin.getDataFolder(), "phrases.yml"), plugin.getLogger()));
                VanilikaCrowd.send(s, "<green>Настройки и фразы перечитаны.");
            }
            default -> {
                VanilikaCrowd.send(s, "/" + label + " list | on | off | reload");
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (a.length == 1 && s.hasPermission("vanilikacrowd.admin")) {
            for (String x : List.of("list", "on", "off", "reload")) if (x.startsWith(a[0].toLowerCase(Locale.ROOT))) out.add(x);
        }
        return out;
    }
}
