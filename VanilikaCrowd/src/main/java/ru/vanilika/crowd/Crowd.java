package ru.vanilika.crowd;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/** Виртуальные игроки: заходят и выходят, пишут в чат, отвечают людям */
final class Crowd {
    static final class Bot {
        final String name;
        final UUID id;
        final int latency;
        long leaveAt;

        Bot(String name, int latency) {
            this.name = name;
            this.id = UUID.nameUUIDFromBytes(("VanilikaCrowd:" + name).getBytes(StandardCharsets.UTF_8));
            this.latency = latency;
        }
    }

    private final VanilikaCrowd plugin;
    private final Random random = new Random();
    private final List<Bot> bots = new ArrayList<>();
    private final java.util.ArrayDeque<String[]> log = new java.util.ArrayDeque<>();
    private Brain brain;
    private TabSink tab;
    private boolean enabled = true;
    private long nextEvent, nextIdle, lastReply;

    Crowd(VanilikaCrowd plugin, Brain brain, TabSink tab) {
        this.plugin = plugin;
        this.brain = brain;
        this.tab = tab;
        this.enabled = plugin.getConfig().getBoolean("enabled", true);
    }

    void setBrain(Brain brain) {
        this.brain = brain;
    }

    boolean enabled() {
        return enabled;
    }

    void setEnabled(boolean on) {
        enabled = on;
        if (!on) removeAll();
    }

    /** Последние сообщения ботов: {время мс, ник, текст}. */
    List<String[]> log() {
        return new ArrayList<>(log);
    }

    List<Bot> bots() {
        return bots;
    }

    private List<? extends Player> viewers() {
        return new ArrayList<>(Bukkit.getOnlinePlayers());
    }

    private long between(String path, long defMin, long defMax, long unit) {
        long min = plugin.getConfig().getLong(path + ".min", defMin);
        long max = Math.max(min, plugin.getConfig().getLong(path + ".max", defMax));
        return (min + (long) (random.nextDouble() * (max - min + 1))) * unit;
    }

    // ---------- вход и выход ----------

    private Bot join() {
        List<String> names = new ArrayList<>(plugin.getConfig().getStringList("names"));
        Set<String> used = new HashSet<>();
        for (Bot b : bots) used.add(b.name.toLowerCase(Locale.ROOT));
        for (Player p : Bukkit.getOnlinePlayers()) used.add(p.getName().toLowerCase(Locale.ROOT));
        names.removeIf(n -> n.isBlank() || n.length() > 16 || used.contains(n.toLowerCase(Locale.ROOT)));
        if (names.isEmpty()) return null;
        Bot bot = new Bot(names.get(random.nextInt(names.size())), 20 + random.nextInt(90));
        bot.leaveAt = System.currentTimeMillis() + between("stay-minutes", 10, 70, 60_000L);
        bots.add(bot);
        if (tab != null) tab.add(viewers(), bot.id, bot.name, bot.latency);
        if (plugin.getConfig().getBoolean("join-messages", true)) {
            Bukkit.broadcast(Component.translatable("multiplayer.player.joined", NamedTextColor.YELLOW, Component.text(bot.name)));
        }
        if (brain.hasPool("hello") && random.nextInt(100) < 20) later(bot, 2000 + random.nextInt(4000), () -> brain.pick("hello", null));
        return bot;
    }

    private void leave(Bot bot) {
        if (!bots.remove(bot)) return;
        if (tab != null) tab.remove(viewers(), bot.id);
        if (plugin.getConfig().getBoolean("join-messages", true)) {
            Bukkit.broadcast(Component.translatable("multiplayer.player.left", NamedTextColor.YELLOW, Component.text(bot.name)));
        }
    }

    void removeAll() {
        for (Bot b : new ArrayList<>(bots)) leave(b);
    }

    /** Новому игроку показываем тех, кто уже «онлайн» */
    void showTo(Player viewer) {
        if (tab == null) return;
        for (Bot b : bots) tab.add(List.of(viewer), b.id, b.name, b.latency);
    }

    // ---------- речь ----------

    private void say(Bot bot, String text) {
        if (text == null || text.isBlank() || !bots.contains(bot)) return;
        log.addLast(new String[]{String.valueOf(System.currentTimeMillis()), bot.name, text});
        while (log.size() > 300) log.pollFirst();
        Bukkit.broadcast(Component.text(bot.name, NamedTextColor.WHITE)
                .append(Component.text(" » ", NamedTextColor.DARK_GRAY))
                .append(Component.text(text, NamedTextColor.WHITE)));
    }

    /** Через паузу (как будто печатает) говорит фразу, которую выберет supplier */
    private void later(Bot bot, long delayMs, java.util.function.Supplier<String> text) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (bots.contains(bot)) say(bot, text.get());
        }, Math.max(1L, delayMs / 50L));
    }

    private long typing(String sample) {
        return 1800 + Math.min(6000, sample.length() * 110L) + random.nextInt(1800);
    }

    /** Сообщение настоящего игрока */
    void onPlayerChat(Player p, String message) {
        if (!enabled || bots.isEmpty()) return;
        String lower = message.toLowerCase(Locale.ROOT);
        Bot addressed = null;
        for (Bot b : bots) {
            String full = b.name.toLowerCase(Locale.ROOT);
            String shortName = full.contains("_") ? full.substring(0, full.indexOf('_')) : full;
            if (lower.contains(full) || (shortName.length() >= 4 && lower.contains(shortName))) {
                addressed = b;
                break;
            }
        }
        String intent = brain.intentOf(message);
        boolean botQuestion = "bot-question".equals(intent);
        long now = System.currentTimeMillis();
        if (!botQuestion && now - lastReply < 6000) return;
        double chance = addressed != null
                ? plugin.getConfig().getDouble("addressed-reply-chance", 0.9)
                : plugin.getConfig().getDouble("reply-chance", 0.45);
        if (!botQuestion && random.nextDouble() > chance) return;
        Bot who = addressed != null ? addressed : bots.get(random.nextInt(bots.size()));
        String reply = brain.reply(message, p.getName());
        if (reply == null) return;
        lastReply = now;
        final String text = reply;
        later(who, typing(text), () -> text);
    }

    void onNewcomer(Player p) {
        if (!enabled || bots.isEmpty() || !plugin.getConfig().getBoolean("greet-newcomers", true)) return;
        if (!brain.hasPool("welcome") || random.nextInt(100) >= 40) return;
        Bot who = bots.get(random.nextInt(bots.size()));
        String name = p.getName();
        later(who, 6000 + random.nextInt(9000), () -> p.isOnline() ? brain.pick("welcome", name) : null);
    }

    // ---------- раз в секунду ----------

    void tick() {
        if (!enabled) return;
        long now = System.currentTimeMillis();
        int real = Bukkit.getOnlinePlayers().size();
        int minReal = plugin.getConfig().getInt("min-real-players", 1);
        int min = Math.max(0, plugin.getConfig().getInt("min-bots", 3));
        int max = Math.max(min, plugin.getConfig().getInt("max-bots", 8));
        if (real < minReal) {
            // людей нет: виртуальные игроки по одному «уходят»
            if (!bots.isEmpty() && now >= nextEvent) {
                leave(bots.get(random.nextInt(bots.size())));
                nextEvent = now + 4000 + random.nextInt(8000);
            }
            return;
        }
        if (now >= nextEvent) {
            nextEvent = now + 15_000 + random.nextInt(50_000);
            Bot old = null;
            for (Bot b : bots) if (now >= b.leaveAt) old = b;
            if (bots.size() < min) {
                join();
            } else if (old != null && bots.size() > min) {
                Bot leaving = old;
                if (brain.hasPool("bye-self") && random.nextInt(100) < 25) {
                    say(leaving, brain.pick("bye-self", null));
                    Bukkit.getScheduler().runTaskLater(plugin, () -> leave(leaving), 40L);
                } else {
                    leave(leaving);
                }
            } else if (bots.size() < max && random.nextInt(100) < 35) {
                join();
            }
        }
        if (!bots.isEmpty() && now >= nextIdle) {
            nextIdle = now + between("idle-chat-seconds", 90, 300, 1000L);
            Bot who = bots.get(random.nextInt(bots.size()));
            say(who, brain.pick("idle", null));
        }
    }
}
