package ru.vanilika.core;

import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;

import java.util.HashSet;
import java.util.Set;

/** Очистка предметов на земле. Сундуки смерти она не трогает: это не предметы. */
final class Cleaner {
    private final VanilikaCore plugin;
    private final Set<Integer> warnings = new HashSet<>();
    private final Set<Material> keep = new HashSet<>();
    private final BossBar bar = BossBar.bossBar(Msg.mm(""), 1f, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
    private int interval;
    private int left;

    Cleaner(VanilikaCore plugin) {
        this.plugin = plugin;
        reload();
    }

    void reload() {
        interval = Math.max(60, plugin.getConfig().getInt("cleaner.interval-seconds", 300));
        warnings.clear();
        warnings.addAll(plugin.getConfig().getIntegerList("cleaner.warnings"));
        keep.clear();
        for (String name : plugin.getConfig().getStringList("cleaner.keep-materials")) {
            Material material = Material.matchMaterial(name);
            if (material != null) keep.add(material);
            else plugin.getLogger().warning("Неизвестный предмет в keep-materials: " + name);
        }
        left = interval;
        hideBar();
    }

    void tick() {
        left--;
        if (left <= 0) {
            clear();
            left = interval;
            hideBar();
            // предупреждение "за 5 минут" совпадает с началом нового цикла
            if (warnings.contains(left)) warn(left);
            return;
        }
        if (warnings.contains(left)) warn(left);
        if (left <= 30) {
            bar.name(Msg.mm("<yellow>Очистка предметов через <white>" + left + " сек."));
            bar.progress(Math.min(1f, left / 30f));
            for (Player player : Bukkit.getOnlinePlayers()) player.showBossBar(bar);
        }
    }

    /** Ручная очистка: сначала 30 секунд предупреждения. */
    void forceSoon() {
        if (left > 30) {
            left = 30;
            warn(30);
        }
    }

    int secondsLeft() { return left; }

    private void warn(int seconds) {
        String when = switch (seconds) {
            case 300 -> "5 минут";
            case 120 -> "2 минуты";
            default -> seconds % 60 == 0 ? (seconds / 60) + " мин." : seconds + " секунд";
        };
        Msg.broadcast("Очистка предметов на земле через <yellow>" + when + "</yellow>!");
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.6f, 1.2f);
        }
    }

    private void clear() {
        int removed = 0;
        for (World world : Bukkit.getWorlds()) {
            for (Item item : world.getEntitiesByClass(Item.class)) {
                if (keep.contains(item.getItemStack().getType())) continue;
                item.remove();
                removed++;
            }
        }
        Msg.broadcast("Очистка завершена, убрано предметов: <green>" + removed);
    }

    private void hideBar() {
        for (Player player : Bukkit.getOnlinePlayers()) player.hideBossBar(bar);
    }

    void shutdown() { hideBar(); }
}
