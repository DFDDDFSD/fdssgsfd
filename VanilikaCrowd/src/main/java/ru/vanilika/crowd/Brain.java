package ru.vanilika.crowd;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Выбор фраз: что ответить на сообщение и что сказать самому. Без нейросети: готовые фразы из phrases.yml. */
final class Brain {
    private static final int FLAGS = Pattern.UNICODE_CASE | Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CHARACTER_CLASS;

    private final Random random = new Random();
    private final Map<String, Pattern> intents = new LinkedHashMap<>();
    private final Map<String, List<String>> pools = new LinkedHashMap<>();
    private final Deque<String> recent = new ArrayDeque<>();

    static Brain load(File file, Logger log) {
        Brain b = new Brain();
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection in = yaml.getConfigurationSection("intents");
        if (in != null) {
            for (String key : in.getKeys(false)) {
                try {
                    b.intents.put(key, Pattern.compile(in.getString(key, ""), FLAGS));
                } catch (PatternSyntaxException e) {
                    log.warning("phrases.yml: неверное выражение в intents." + key + ": " + e.getDescription());
                }
            }
        }
        for (String key : yaml.getKeys(false)) {
            if (key.equals("intents")) continue;
            List<String> list = new ArrayList<>();
            for (String s : yaml.getStringList(key)) if (!s.isBlank()) list.add(s);
            if (!list.isEmpty()) b.pools.put(key, list);
        }
        return b;
    }

    /** Случайная фраза из набора, не повторяя недавние */
    String pick(String pool, String player) {
        List<String> list = pools.get(pool);
        if (list == null || list.isEmpty()) return null;
        String chosen = list.get(random.nextInt(list.size()));
        for (int i = 0; i < 6 && recent.contains(chosen); i++) chosen = list.get(random.nextInt(list.size()));
        recent.addLast(chosen);
        while (recent.size() > 25) recent.removeFirst();
        return humanize(chosen.replace("{player}", player == null ? "" : player));
    }

    /** Ответ на сообщение игрока; null, если отвечать нечего */
    String reply(String message, String player) {
        String intent = intentOf(message);
        String text = intent == null ? null : pick(intent, player);
        // ничего не подошло: всё равно что-то отвечаем, чтобы не молчали
        return text != null ? text : pick("fallback", player);
    }

    String intentOf(String message) {
        // порядок такой же, как в phrases.yml: сверху вниз, первое подходящее
        for (Map.Entry<String, Pattern> e : intents.entrySet()) {
            if (pools.containsKey(e.getKey()) && e.getValue().matcher(message).find()) return e.getKey();
        }
        return null;
    }

    /** Чтобы текст выглядел как у живого игрока: иногда с маленькой буквы, без точки в конце */
    private String humanize(String s) {
        if (s.isEmpty()) return s;
        if (random.nextInt(100) < 35 && Character.isUpperCase(s.charAt(0))) s = Character.toLowerCase(s.charAt(0)) + s.substring(1);
        if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        if (s.length() > 6 && random.nextInt(100) < 4) {
            int i = 1 + random.nextInt(s.length() - 3);
            if (Character.isLetter(s.charAt(i)) && Character.isLetter(s.charAt(i + 1))) {
                s = s.substring(0, i) + s.charAt(i + 1) + s.charAt(i) + s.substring(i + 2);
            }
        }
        return s;
    }

    boolean hasPool(String name) {
        return pools.containsKey(name);
    }
}
