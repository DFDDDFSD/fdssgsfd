package ru.vanilika.court;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Суд: разбирает переписку двух игроков и выносит рекомендацию. Никого не наказывает. */
public final class VanilikaCourt extends JavaPlugin implements Listener, TabExecutor {
    private static final MiniMessage MM = MiniMessage.miniMessage();

    /** Сообщение чата. to - кому адресовано (ник игрока или бота) или null. */
    private record Msg(long time, String from, String text, String to, boolean bot) {}

    private final ArrayDeque<Msg> log = new ArrayDeque<>();
    private final List<String> prefixes = new ArrayList<>();
    private final Set<String> exact = new HashSet<>(), soft = new HashSet<>(), exceptions = new HashSet<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        load();
        getServer().getPluginManager().registerEvents(this, this);
        getCommand("court").setExecutor(this);
        getCommand("court").setTabCompleter(this);
    }

    private void load() {
        prefixes.clear();
        exact.clear();
        soft.clear();
        exceptions.clear();
        for (String s : getConfig().getStringList("insults.prefixes")) prefixes.add(norm(s));
        for (String s : getConfig().getStringList("insults.exact")) exact.add(norm(s));
        for (String s : getConfig().getStringList("insults.soft")) soft.add(norm(s));
        for (String s : getConfig().getStringList("insults.exceptions")) exceptions.add(norm(s));
    }

    private static String norm(String s) {
        return s.toLowerCase(Locale.ROOT).replace('ё', 'е');
    }

    // ---------- боты (VanilikaCrowd) ----------

    private Plugin crowd() {
        Plugin p = Bukkit.getPluginManager().getPlugin("VanilikaCrowd");
        return p != null && p.isEnabled() ? p : null;
    }

    private boolean isBot(String name) {
        Plugin p = crowd();
        if (p == null) return false;
        try {
            Method m = p.getClass().getMethod("isBot", String.class);
            return (Boolean) m.invoke(p, name);
        } catch (Throwable e) {
            return false;
        }
    }

    @SuppressWarnings("unchecked")
    private List<String[]> botLog() {
        Plugin p = crowd();
        if (p == null) return List.of();
        try {
            return (List<String[]>) p.getClass().getMethod("botLog").invoke(p);
        } catch (Throwable e) {
            return List.of();
        }
    }

    // ---------- запись чата ----------

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        String text = PlainTextComponentSerializer.plainText().serialize(event.message());
        String from = event.getPlayer().getName();
        long now = System.currentTimeMillis();
        synchronized (log) {
            String to = addressee(from, text, now);
            log.addLast(new Msg(now, from, text, to, false));
            while (log.size() > getConfig().getInt("keep-messages", 500)) log.pollFirst();
        }
    }

    /** Кому адресовано: упомянут ник (игрока или бота) или это ответ на чьё-то свежее сообщение. */
    private String addressee(String from, String text, long now) {
        String low = norm(text);
        String found = null;
        int best = Integer.MAX_VALUE;
        List<String> names = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) names.add(p.getName());
        for (String n : getConfig().getStringList("names-hint")) names.add(n);
        Plugin c = crowd();
        if (c != null) {
            for (String n : c.getConfig().getStringList("names")) names.add(n);
        }
        for (String n : names) {
            if (n.equalsIgnoreCase(from)) continue;
            int i = low.indexOf(norm(n));
            if (i >= 0 && i < best && n.length() >= 3) {
                best = i;
                found = n;
            }
        }
        if (found != null) return found;
        long window = getConfig().getLong("reply-seconds", 20) * 1000L;
        for (var it = log.descendingIterator(); it.hasNext(); ) {
            Msg m = it.next();
            if (now - m.time > window) break;
            if (!m.from.equalsIgnoreCase(from)) return m.from;
        }
        return null;
    }

    // ---------- слова ----------

    /** Число оскорблений в тексте. named: адресат назван (тогда считаются и мягкие слова). */
    private int insults(String text, boolean named) {
        int count = 0;
        for (String raw : norm(text).split("[^\\p{L}\\p{N}-]+")) {
            if (raw.length() < 2 || exceptions.contains(raw)) continue;
            boolean hit = exact.contains(raw);
            if (!hit) for (String p : prefixes) if (raw.startsWith(p)) { hit = true; break; }
            if (hit && soft.contains(raw) && !named) hit = false;
            if (hit) count++;
        }
        return count;
    }

    // ---------- суд ----------

    private static final class Side {
        final String name;
        int said, insultsToOther, insultsToBot, insultsToChat, insultsReceived, fromBotProvoke;
        long firstInsult = Long.MAX_VALUE;
        final List<String> quotes = new ArrayList<>();

        Side(String name) {
            this.name = name;
        }
    }

    private void judge(CommandSender judge, String a, String b) {
        long now = System.currentTimeMillis();
        long from = now - getConfig().getLong("window-minutes", 15) * 60_000L;
        Side sa = new Side(a), sb = new Side(b);
        List<Msg> relevant = new ArrayList<>();
        synchronized (log) {
            for (Msg m : log) {
                if (m.time < from) continue;
                boolean mine = m.from.equalsIgnoreCase(a) || m.from.equalsIgnoreCase(b);
                boolean toMine = m.to != null && (m.to.equalsIgnoreCase(a) || m.to.equalsIgnoreCase(b));
                if (mine || toMine) relevant.add(m);
            }
        }
        // сообщения ботов в окне
        List<Msg> botMsgs = new ArrayList<>();
        for (String[] row : botLog()) {
            long t = Long.parseLong(row[0]);
            if (t < from) continue;
            Msg m = new Msg(t, row[1], row[2], null, true);
            botMsgs.add(m);
        }

        boolean botTouched = false;
        for (Msg m : relevant) {
            Side s = m.from.equalsIgnoreCase(a) ? sa : m.from.equalsIgnoreCase(b) ? sb : null;
            if (s == null) continue;
            s.said++;
            Side other = s == sa ? sb : sa;
            boolean named = m.to != null;
            int n = insults(m.text, named);
            if (n == 0) continue;
            if (m.to == null) {
                s.insultsToChat += n;
            } else if (m.to.equalsIgnoreCase(other.name)) {
                s.insultsToOther += n;
                other.insultsReceived += n;
                s.firstInsult = Math.min(s.firstInsult, m.time);
                if (s.quotes.size() < 3) s.quotes.add(m.text);
            } else if (isBot(m.to)) {
                s.insultsToBot += n;
                botTouched = true;
            } else {
                s.insultsToChat += n;
            }
        }
        // ответил ли кто-то из участников сразу после сообщения бота (возможная провокация/путаница)
        for (Msg bm : botMsgs) {
            for (Msg m : relevant) {
                if (m.time > bm.time && m.time - bm.time < 25_000 && m.to != null && m.to.equalsIgnoreCase(bm.from)
                        && (m.from.equalsIgnoreCase(a) || m.from.equalsIgnoreCase(b))) {
                    Side s = m.from.equalsIgnoreCase(a) ? sa : sb;
                    s.fromBotProvoke++;
                    botTouched = true;
                }
            }
        }

        broadcastVerdict(judge, sa, sb, botTouched, relevant.size());
    }

    private String tier(Side s, Side other) {
        int n = s.insultsToOther;
        boolean first = s.firstInsult < other.firstInsult;
        boolean provoked = other.firstInsult < s.firstInsult;
        int level = n >= getConfig().getInt("verdicts.mute-long-from", 6) ? 3
                : n >= getConfig().getInt("verdicts.mute-short-from", 3) ? 2
                : n >= getConfig().getInt("verdicts.warn-from", 1) ? 1 : 0;
        if (level > 0 && first && other.insultsToOther > 0 && level < 3) level++;      // начал ссору
        if (level > 1 && provoked) level--;                                              // ответил на оскорбление
        return level == 0 ? "ok" : level == 1 ? "warn" : level == 2 ? "short" : "long";
    }

    private void broadcastVerdict(CommandSender judge, Side a, Side b, boolean botTouched, int msgCount) {
        String pre = getConfig().getString("messages.prefix", "<gold>Суд");
        List<String> lines = new ArrayList<>();
        lines.add("");
        lines.add(pre + " <dark_gray>»</dark_gray> <white>Дело: <yellow>" + a.name + "</yellow> и <yellow>" + b.name + "</yellow>");
        lines.add("<dark_gray>Разобрано сообщений: " + msgCount + " за последние " + getConfig().getInt("window-minutes", 15) + " мин</dark_gray>");
        if (msgCount == 0) {
            lines.add("<gray>Переписки между этими игроками не найдено. Решать нечего.");
            send(lines, judge, List.of());
            return;
        }
        List<String> cmds = new ArrayList<>();
        for (Side[] pair : new Side[][]{{a, b}, {b, a}}) {
            Side s = pair[0], o = pair[1];
            lines.add("");
            lines.add("<gold>▸ " + s.name + "</gold> <gray>(сообщений: " + s.said + ")");
            lines.add("<gray>  Оскорблений в адрес " + o.name + ": <white>" + s.insultsToOther
                    + (s.insultsToBot > 0 ? "<gray>, в адрес бота: <white>" + s.insultsToBot : "")
                    + (s.insultsToChat > 0 ? "<gray>, в общий чат: <white>" + s.insultsToChat : ""));
            if (!s.quotes.isEmpty()) lines.add("<dark_gray>  Например: «" + trim(s.quotes.get(0)) + "»");
            String t = tier(s, o);
            boolean first = s.insultsToOther > 0 && s.firstInsult < o.firstInsult;
            boolean provoked = s.insultsToOther > 0 && o.firstInsult < s.firstInsult;
            if (first) lines.add("<red>  Начал ссору первым.");
            if (provoked) lines.add("<yellow>  Отвечал на оскорбления, сам начал не он.");
            switch (t) {
                case "ok" -> lines.add("<green>  Решение: нарушений против игрока нет, оправдан.");
                case "warn" -> {
                    lines.add("<yellow>  Решение: устное предупреждение.");
                }
                case "short" -> {
                    lines.add("<gold>  Решение: мут на " + getConfig().getString("verdicts.mute-short", "30m") + ".");
                    cmds.add("/tempmute " + s.name + " " + getConfig().getString("verdicts.mute-short", "30m") + " оскорбления игрока");
                }
                default -> {
                    lines.add("<red>  Решение: мут на " + getConfig().getString("verdicts.mute-long", "3h") + ".");
                    cmds.add("/tempmute " + s.name + " " + getConfig().getString("verdicts.mute-long", "3h") + " оскорбления игрока");
                    if (s.insultsToOther >= getConfig().getInt("verdicts.ban-hint-from", 12))
                        lines.add("<dark_red>  При повторе стоит рассмотреть временный бан (решает модератор).");
                }
            }
            if (s.insultsToBot > 0) lines.add("<gray>  Оскорбления в адрес бота не считаются нарушением против игрока.");
        }
        if (botTouched) {
            lines.add("");
            lines.add("<aqua>ℹ В переписке участвовали виртуальные игроки (боты) сервера. Их реплики — не настоящие люди, наказывать за ссору с ботом не нужно.");
        }
        lines.add("");
        lines.add("<dark_gray>Это рекомендация суда. Никто не наказан автоматически, решение за модератором.");
        send(lines, judge, cmds);
    }

    private static String trim(String s) {
        return s.length() > 60 ? s.substring(0, 57) + "..." : s;
    }

    private void send(List<String> lines, CommandSender judge, List<String> cmds) {
        Component all = Component.empty();
        for (int i = 0; i < lines.size(); i++) {
            all = all.append(MM.deserialize(lines.get(i)));
            if (i + 1 < lines.size()) all = all.append(Component.newline());
        }
        Bukkit.broadcast(all);
        // судье и модераторам отдельно кликабельные команды
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!p.hasPermission("vanilikacourt.judge")) continue;
            for (String c : cmds) {
                p.sendMessage(MM.deserialize("<gray>Предложенная команда: ").append(
                        Component.text(c, net.kyori.adventure.text.format.NamedTextColor.YELLOW).clickEvent(ClickEvent.suggestCommand(c))));
            }
        }
        getLogger().info("Суд: " + lines.size() + " строк решения, судья " + judge.getName());
    }

    // ---------- команда ----------

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("vanilikacourt.judge")) {
            sender.sendMessage(MM.deserialize("<red>Суд могут вызывать только модераторы."));
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            reloadConfig();
            load();
            sender.sendMessage(MM.deserialize("<green>VanilikaCourt: настройки перезагружены."));
            return true;
        }
        if (args.length < 2) {
            sender.sendMessage(MM.deserialize("<gray>Использование: <yellow>/court <ник1> <ник2></yellow>"));
            return true;
        }
        String a = canonical(args[0]), b = canonical(args[1]);
        if (a.equalsIgnoreCase(b)) {
            sender.sendMessage(MM.deserialize("<red>Нужны два разных игрока."));
            return true;
        }
        if (isBot(a) || isBot(b)) {
            sender.sendMessage(MM.deserialize("<red>" + (isBot(a) ? a : b) + " — виртуальный игрок (бот), судить его нельзя."));
            return true;
        }
        Bukkit.getScheduler().runTask(this, () -> judge(sender, a, b));
        return true;
    }

    private String canonical(String n) {
        Player p = Bukkit.getPlayerExact(n);
        return p != null ? p.getName() : n;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length <= 2) return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
        return List.of();
    }
}
