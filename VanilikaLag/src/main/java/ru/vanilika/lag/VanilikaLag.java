package ru.vanilika.lag;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Animals;
import org.bukkit.entity.Boss;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.SpawnCategory;
import org.bukkit.entity.Tameable;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityBreedEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public final class VanilikaLag extends JavaPlugin implements Listener {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final int MONSTER = 0, ANIMAL = 1, WATER = 2, AMBIENT = 3, AXOLOTL = 4;
    private static final String[] KEYS = {"monster", "animal", "water", "ambient", "axolotl"};

    /** Счётчики мобов чанка с кратким кэшем, чтобы не пересчитывать на каждый спавн. */
    private static final class Counts {
        long time;
        final int[] n = new int[5];
        int total;
    }

    private final Map<UUID, Map<Long, Counts>> cache = new HashMap<>();
    private final Set<org.bukkit.entity.EntityType> excluded = EnumSet.noneOf(org.bukkit.entity.EntityType.class);
    private final Set<CreatureSpawnEvent.SpawnReason> reasons = EnumSet.noneOf(CreatureSpawnEvent.SpawnReason.class);
    private boolean emergency;
    private int itemCountdown;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        load();
        getServer().getPluginManager().registerEvents(this, this);
        // чистка мобов
        getServer().getScheduler().runTaskTimer(this, this::cleanupMobs, 600L, Math.max(5, getConfig().getLong("cleanup.interval-seconds", 60)) * 20L);
        // режим лагов
        getServer().getScheduler().runTaskTimer(this, this::checkEmergency, 200L, 100L);
        // предметы: раз в секунду
        itemCountdown = (int) (getConfig().getDouble("items.interval-minutes", 5) * 60);
        getServer().getScheduler().runTaskTimer(this, this::itemTick, 20L, 20L);
        // кэш чистим раз в минуту
        getServer().getScheduler().runTaskTimer(this, () -> {
            long now = System.currentTimeMillis();
            for (Map<Long, Counts> m : cache.values()) m.values().removeIf(c -> now - c.time > 10_000);
        }, 1200L, 1200L);
        getLogger().info("VanilikaLag включён: лимит врагов в чанке " + getConfig().getInt("chunk-limits.monster", 4));
    }

    private void load() {
        excluded.clear();
        for (String s : getConfig().getStringList("chunk-limits.exclude")) {
            try {
                excluded.add(org.bukkit.entity.EntityType.valueOf(s.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ignored) {
                getLogger().warning("Неизвестный тип существа: " + s);
            }
        }
        reasons.clear();
        for (String s : getConfig().getStringList("chunk-limits.reasons")) {
            try {
                reasons.add(CreatureSpawnEvent.SpawnReason.valueOf(s.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException ignored) {
                getLogger().warning("Неизвестная причина спавна: " + s);
            }
        }
        for (World w : Bukkit.getWorlds()) applyWorld(w);
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        applyWorld(event.getWorld());
    }

    /** Системные лимиты и интервалы спавна мира. */
    private void applyWorld(World w) {
        var c = getConfig();
        setLimit(w, SpawnCategory.MONSTER, c.getInt("spawn.world-limits.monster", 0));
        setLimit(w, SpawnCategory.ANIMAL, c.getInt("spawn.world-limits.animal", 0));
        setLimit(w, SpawnCategory.WATER_ANIMAL, c.getInt("spawn.world-limits.water-animal", 0));
        setLimit(w, SpawnCategory.WATER_AMBIENT, c.getInt("spawn.world-limits.water-ambient", 0));
        setLimit(w, SpawnCategory.AMBIENT, c.getInt("spawn.world-limits.ambient", 0));
        int tm = c.getInt("spawn.ticks-per-spawn.monster", 0);
        int ta = c.getInt("spawn.ticks-per-spawn.animal", 0);
        if (tm > 0) w.setTicksPerSpawns(SpawnCategory.MONSTER, tm);
        if (ta > 0) w.setTicksPerSpawns(SpawnCategory.ANIMAL, ta);
    }

    private void setLimit(World w, SpawnCategory cat, int value) {
        if (value > 0) w.setSpawnLimit(cat, value);
    }

    // ---------- сообщения ----------

    private Component msg(String key, String... repl) {
        String text = getConfig().getString("messages." + key, "");
        for (int i = 0; i + 1 < repl.length; i += 2) text = text.replace(repl[i], repl[i + 1]);
        return MM.deserialize(getConfig().getString("messages.prefix", "") + text);
    }

    // ---------- счётчики мобов ----------

    private static int category(SpawnCategory cat) {
        return switch (cat) {
            case MONSTER -> MONSTER;
            case ANIMAL -> ANIMAL;
            case WATER_ANIMAL, WATER_AMBIENT, WATER_UNDERGROUND_CREATURE -> WATER;
            case AMBIENT -> AMBIENT;
            case AXOLOTL -> AXOLOTL;
            default -> -1;
        };
    }

    private Counts counts(Chunk chunk) {
        Map<Long, Counts> map = cache.computeIfAbsent(chunk.getWorld().getUID(), k -> new HashMap<>());
        long key = ((long) chunk.getX() << 32) ^ (chunk.getZ() & 0xffffffffL);
        long now = System.currentTimeMillis();
        Counts c = map.get(key);
        if (c != null && now - c.time < 2000) return c;
        c = new Counts();
        c.time = now;
        for (Entity e : chunk.getEntities()) {
            if (e instanceof Player || !(e instanceof LivingEntity) || excluded.contains(e.getType())) continue;
            c.total++;
            int cat = category(e.getSpawnCategory());
            if (cat >= 0) c.n[cat]++;
        }
        map.put(key, c);
        return c;
    }

    private double factor() {
        return emergency ? getConfig().getDouble("emergency.limit-factor", 0.5) : 1.0;
    }

    private double chanceFactor() {
        return emergency ? getConfig().getDouble("emergency.chance-factor", 0.4) : 1.0;
    }

    private int totalLimit() {
        int base = getConfig().getInt("chunk-limits.total", 0);
        if (base <= 0) return Integer.MAX_VALUE;
        return Math.max(1, (int) Math.round(base * factor()));
    }

    private int limit(int cat) {
        int base = getConfig().getInt("chunk-limits." + KEYS[cat], 0);
        if (base <= 0) return Integer.MAX_VALUE;
        return Math.max(1, (int) Math.round(base * factor()));
    }

    // ---------- спавн ----------

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent event) {
        if (!reasons.contains(event.getSpawnReason())) return;
        if (event.getEntity() instanceof Player) return;
        if (excluded.contains(event.getEntityType())) return;
        int cat = category(event.getEntity().getSpawnCategory());
        if (cat < 0 && event.getEntity() instanceof LivingEntity) cat = -1;
        boolean natural = event.getSpawnReason() == CreatureSpawnEvent.SpawnReason.NATURAL
                || event.getSpawnReason() == CreatureSpawnEvent.SpawnReason.CHUNK_GEN;

        // реже спавн: часть естественных появлений просто не происходит
        if (natural) {
            double chance = cat < 0 ? 1.0 : cat == MONSTER ? getConfig().getDouble("spawn.monster-chance", 1.0)
                    : cat == ANIMAL ? getConfig().getDouble("spawn.animal-chance", 1.0) : 1.0;
            chance *= chanceFactor();
            if (chance < 1.0 && ThreadLocalRandom.current().nextDouble() > chance) {
                event.setCancelled(true);
                return;
            }
        }

        Counts c = counts(event.getLocation().getChunk());
        if (c.total >= totalLimit() || (cat >= 0 && c.n[cat] >= limit(cat))) {
            event.setCancelled(true);
            return;
        }
        c.total++;
        if (cat >= 0) c.n[cat]++;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreed(EntityBreedEvent event) {
        int max = getConfig().getInt("breeding.max-animals-per-chunk", 0);
        Counts c = counts(event.getEntity().getLocation().getChunk());
        boolean totalFull = c.total >= totalLimit();
        if (!totalFull && (max <= 0 || c.n[ANIMAL] < max)) {
            c.total++;
            c.n[ANIMAL]++;
            return;
        }
        event.setCancelled(true);
        if (event.getBreeder() instanceof Player p) p.sendActionBar(MM.deserialize(getConfig().getString("messages.breed-limit", "")));
    }

    // ---------- чистка мобов ----------

    private static boolean removable(Entity e) {
        if (e instanceof Player || e instanceof Boss) return false;
        if (!(e instanceof LivingEntity le)) return false;
        if (e.customName() != null || le.isLeashed() || e.isPersistent()) return false;
        if (e instanceof Tameable t && t.isTamed()) return false;
        if (!e.getPassengers().isEmpty() || e.isInsideVehicle()) return false;
        return true;
    }

    /** Удаляет лишних врагов в чанках, где их намного больше лимита. Возвращает число удалённых. */
    private int cleanupMobs() {
        if (!getConfig().getBoolean("cleanup.enabled", true)) return 0;
        double factor = getConfig().getDouble("cleanup.monster-factor", 2.0);
        int hard = (int) Math.max(1, Math.ceil(limit(MONSTER) * factor));
        boolean total = getConfig().getBoolean("cleanup.enforce-total", false) && totalLimit() != Integer.MAX_VALUE;
        if (limit(MONSTER) == Integer.MAX_VALUE && !total) return 0;
        int removed = 0;
        for (World w : Bukkit.getWorlds()) {
            Map<Long, List<Entity>> byChunk = new HashMap<>();
            for (Entity e : w.getEntities()) {
                if (total) {
                    if (!(e instanceof LivingEntity) || e instanceof Player || excluded.contains(e.getType())) continue;
                } else if (e.getSpawnCategory() != SpawnCategory.MONSTER) continue;
                long key = ((long) (e.getLocation().getBlockX() >> 4) << 32) ^ ((e.getLocation().getBlockZ() >> 4) & 0xffffffffL);
                byChunk.computeIfAbsent(key, k -> new ArrayList<>()).add(e);
            }
            for (List<Entity> list : byChunk.values()) {
                int allowed = total ? totalLimit() : hard;
                if (list.size() <= allowed) continue;
                // сначала самые «старые» (дольше живут)
                list.sort(Comparator.comparingInt(Entity::getTicksLived).reversed());
                int excess = list.size() - allowed;
                for (Entity e : list) {
                    if (excess <= 0) break;
                    if (!removable(e)) continue;
                    e.remove();
                    removed++;
                    excess--;
                }
            }
        }
        cache.clear();
        return removed;
    }

    // ---------- предметы ----------

    private boolean keep(Item item) {
        ItemStack stack = item.getItemStack();
        if (getConfig().getBoolean("items.keep-enchanted", true) && !stack.getEnchantments().isEmpty()) return true;
        if (getConfig().getBoolean("items.keep-named", true) && stack.hasItemMeta() && stack.getItemMeta().hasDisplayName()) return true;
        if (stack.getType() == Material.AIR) return true;
        String name = stack.getType().name();
        for (String pattern : getConfig().getStringList("items.keep")) {
            String p = pattern.toUpperCase(Locale.ROOT);
            if (p.startsWith("*") && p.endsWith("*") && p.length() > 2 && name.contains(p.substring(1, p.length() - 1))) return true;
            if (p.startsWith("*") && name.endsWith(p.substring(1))) return true;
            if (p.endsWith("*") && name.startsWith(p.substring(0, p.length() - 1))) return true;
            if (name.equals(p)) return true;
        }
        return false;
    }

    private int clearItems() {
        int minAge = (int) (getConfig().getDouble("items.min-age-seconds", 15) * 20);
        int count = 0;
        for (World w : Bukkit.getWorlds()) {
            for (Item item : w.getEntitiesByClass(Item.class)) {
                if (item.getTicksLived() < minAge || keep(item)) continue;
                item.remove();
                count += item.getItemStack().getAmount();
            }
        }
        return count;
    }

    private void itemTick() {
        if (!getConfig().getBoolean("items.enabled", true)) return;
        itemCountdown--;
        if (getConfig().getIntegerList("items.warn-seconds").contains(itemCountdown)) {
            Bukkit.broadcast(msg("items-warn", "{seconds}", String.valueOf(itemCountdown)));
        }
        if (itemCountdown <= 0) {
            int count = clearItems();
            Bukkit.broadcast(msg("items-done", "{count}", String.valueOf(count)));
            itemCountdown = (int) (getConfig().getDouble("items.interval-minutes", 5) * 60);
        }
    }

    // ---------- режим лагов ----------

    private void checkEmergency() {
        if (!getConfig().getBoolean("emergency.enabled", true)) return;
        double tps = Math.min(20.0, Bukkit.getTPS()[0]);
        String text = String.format(Locale.US, "%.1f", tps);
        if (!emergency && tps < getConfig().getDouble("emergency.tps-below", 16.0)) {
            emergency = true;
            notifyStaff("emergency-on", text);
            cleanupMobs();
        } else if (emergency && tps > getConfig().getDouble("emergency.tps-above", 18.5)) {
            emergency = false;
            notifyStaff("emergency-off", text);
        }
    }

    private void notifyStaff(String key, String tps) {
        if (!getConfig().getBoolean("emergency.notify-staff", true)) return;
        Component c = msg(key, "{tps}", tps);
        for (Player p : Bukkit.getOnlinePlayers()) if (p.hasPermission("vanilikalag.admin")) p.sendMessage(c);
        getLogger().info(key + " (TPS " + tps + ")");
    }

    // ---------- команда ----------

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        boolean admin = sender.hasPermission("vanilikalag.admin");
        if (!sub.isEmpty() && !admin) {
            sender.sendMessage(MM.deserialize("<red>Нет прав."));
            return true;
        }
        switch (sub) {
            case "clear" -> sender.sendMessage(msg("items-done", "{count}", String.valueOf(clearItems())));
            case "mobs" -> sender.sendMessage(MM.deserialize(getConfig().getString("messages.prefix", "")
                    + "<gray>Удалено лишних врагов: <yellow>" + cleanupMobs()));
            case "reload" -> {
                reloadConfig();
                load();
                sender.sendMessage(MM.deserialize(getConfig().getString("messages.prefix", "") + "<green>Настройки перезагружены."));
            }
            case "chunks" -> chunks(sender);
            default -> status(sender);
        }
        return true;
    }

    private void status(CommandSender sender) {
        double[] tps = Bukkit.getTPS();
        double mspt = Bukkit.getAverageTickTime();
        Runtime rt = Runtime.getRuntime();
        long used = (rt.totalMemory() - rt.freeMemory()) / 1048576, max = rt.maxMemory() / 1048576;
        String color = tps[0] >= 18 ? "green" : tps[0] >= 15 ? "yellow" : "red";
        String prefix = getConfig().getString("messages.prefix", "");
        sender.sendMessage(MM.deserialize(prefix + "<gray>TPS: <" + color + ">" + String.format(Locale.US, "%.1f", Math.min(20, tps[0]))
                + "</" + color + "> <dark_gray>|</dark_gray> <gray>тик: <white>" + String.format(Locale.US, "%.1f", mspt) + " мс"
                + " <dark_gray>|</dark_gray> <gray>память: <white>" + used + "/" + max + " МБ"
                + (emergency ? " <dark_gray>|</dark_gray> <red>режим лагов" : "")));
        for (World w : Bukkit.getWorlds()) {
            int mobs = 0, items = 0, other = 0;
            for (Entity e : w.getEntities()) {
                if (e instanceof Item) items++;
                else if (e instanceof LivingEntity && !(e instanceof Player)) mobs++;
                else if (!(e instanceof Player)) other++;
            }
            sender.sendMessage(MM.deserialize("<dark_gray> • <white>" + w.getName() + "<gray>: мобов <white>" + mobs + "<gray>, предметов <white>" + items
                    + "<gray>, прочих <white>" + other + "<gray>, чанков <white>" + w.getLoadedChunks().length));
        }
    }

    private void chunks(CommandSender sender) {
        List<String[]> rows = new ArrayList<>();
        Map<String, Integer> total = new HashMap<>();
        for (World w : Bukkit.getWorlds()) {
            for (Entity e : w.getEntities()) {
                if (e instanceof Player) continue;
                String key = w.getName() + ";" + (e.getLocation().getBlockX() >> 4) + ";" + (e.getLocation().getBlockZ() >> 4);
                total.merge(key, 1, Integer::sum);
            }
        }
        total.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(8).forEach(en -> {
            String[] k = en.getKey().split(";");
            int x = Integer.parseInt(k[1]) * 16 + 8, z = Integer.parseInt(k[2]) * 16 + 8;
            sender.sendMessage(MM.deserialize("<dark_gray> • <white>" + en.getValue() + " <gray>сущностей: <white>" + k[0] + " " + x + " " + z));
        });
        if (total.isEmpty()) sender.sendMessage(MM.deserialize("<gray>Сущностей нет."));
        else sender.sendMessage(MM.deserialize("<dark_gray>Самые тяжёлые чанки (координаты центра). Если там ферма - это нормально."));
    }
}
