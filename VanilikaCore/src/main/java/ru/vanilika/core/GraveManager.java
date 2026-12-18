package ru.vanilika.core;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;

/** Сундуки смерти: вещи лежат в памяти плагина, а в мире только картинка. */
final class GraveManager implements Listener, CommandExecutor {
    private final VanilikaCore plugin;
    private final NamespacedKey key;
    private final File file;
    private final Map<UUID, Grave> graves = new LinkedHashMap<>();
    private final Map<UUID, Location> lastSafe = new HashMap<>();
    private final Map<UUID, Long> cooldown = new HashMap<>();
    private final Map<UUID, Long> protectedUntil = new HashMap<>();
    private boolean dirty;
    private int saveTimer;

    GraveManager(VanilikaCore plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "grave");
        this.file = new File(plugin.getDataFolder(), "graves.yml");
        load();
    }

    // ---------- смерть ----------

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent event) {
        if (event.getKeepInventory()) return;
        Player player = event.getEntity();
        List<ItemStack> drops = new ArrayList<>();
        for (ItemStack item : event.getDrops()) {
            if (item != null && !item.getType().isAir()) drops.add(item.clone());
        }
        int xp = event.getDroppedExp();
        if (drops.isEmpty() && xp <= 0) return;

        Location at = graveLocation(player);
        Grave grave = new Grave(UUID.randomUUID(), player.getUniqueId(), player.getName(),
                at.getWorld().getName(), at.getX(), at.getY(), at.getZ());
        grave.xp = xp;
        grave.secondsLeft = Math.max(30, plugin.getConfig().getInt("graves.lifetime-seconds", 300));

        // запоминаем слоты, чтобы вернуть броню и хотбар на свои места
        List<ItemStack> remaining = new ArrayList<>(drops);
        ItemStack[] contents = player.getInventory().getContents();
        for (int slot = 0; slot < contents.length; slot++) {
            ItemStack item = contents[slot];
            if (item == null || item.getType().isAir()) continue;
            int index = remaining.indexOf(item);
            if (index >= 0) grave.items.add(new Grave.Stored(slot, remaining.remove(index)));
        }
        for (ItemStack item : remaining) grave.items.add(new Grave.Stored(-1, item));

        graves.put(grave.id, grave);
        // если записать на диск не вышло, оставляем обычный дроп, чтобы вещи не пропали
        if (!save()) {
            graves.remove(grave.id);
            return;
        }
        event.getDrops().clear();
        event.setDroppedExp(0);
        spawnVisuals(grave);

        Msg.send(player, "Упс, вы умерли! Сундук с вещами: <white>" + at.getBlockX() + " "
                + at.getBlockY() + " " + at.getBlockZ() + "</white>. Он исчезнет через <yellow>"
                + Msg.time(grave.secondsLeft) + "</yellow>.");
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        if (own(player.getUniqueId()).isEmpty()) return;
        Msg.send(player, "Пишите <click:run_command:'/vanilresi'><yellow><bold><underlined>/vanilresi</underlined></bold></yellow></click>, "
                + "чтобы вернуться на место смерти (можно нажать).");
    }

    /** Где ставить сундук: в лаве и пустоте - на последнем безопасном месте. */
    private Location graveLocation(Player player) {
        Location death = player.getLocation();
        World world = death.getWorld();
        boolean inVoid = death.getY() < world.getMinHeight();
        if (inVoid || death.getBlock().getType() == Material.LAVA) {
            Location safe = lastSafe.get(player.getUniqueId());
            if (safe != null && safe.getWorld().equals(world)) return safe.clone();
        }
        Location result = death.getBlock().getLocation().add(0.5, 0, 0.5);
        result.setY(Math.max(world.getMinHeight() + 1, Math.min(result.getY(), world.getMaxHeight() - 1)));
        // умер в воздухе (элитры, падение): опускаем сундук на землю
        Block block = result.getBlock();
        while (block.getY() > world.getMinHeight() && block.getType() != Material.WATER
                && block.getRelative(0, -1, 0).isPassable() && block.getRelative(0, -1, 0).getType() != Material.WATER) {
            block = block.getRelative(0, -1, 0);
        }
        if (block.getY() <= world.getMinHeight() || block.getType() == Material.LAVA) {
            Location safe = lastSafe.get(player.getUniqueId());
            if (safe != null && safe.getWorld().equals(world)) return safe.clone();
            return result;
        }
        result.setY(block.getY());
        return result;
    }

    // ---------- забрать вещи ----------

    @EventHandler
    public void onClick(PlayerInteractEntityEvent event) {
        Grave grave = graveOf(event.getRightClicked());
        if (grave == null) return;
        event.setCancelled(true);
        if (event.getHand() == EquipmentSlot.HAND) claim(event.getPlayer(), grave);
    }

    private Grave graveOf(Entity entity) {
        String id = entity.getPersistentDataContainer().get(key, PersistentDataType.STRING);
        return id == null ? null : graves.get(UUID.fromString(id));
    }

    private void claim(Player player, Grave grave) {
        if (player.isDead() || player.getGameMode() == GameMode.SPECTATOR) return;
        if (!player.getUniqueId().equals(grave.owner)) {
            player.sendActionBar(MiniMessage.miniMessage().deserialize(
                    "<red>Это вещи игрока <name>, забрать их может только он.",
                    Placeholder.unparsed("name", grave.ownerName)));
            return;
        }
        // защита от повторного нажатия на уже забранный сундук
        if (graves.get(grave.id) != grave) return;

        PlayerInventory inventory = player.getInventory();
        List<ItemStack> rest = new ArrayList<>();
        for (Grave.Stored stored : grave.items) {
            int slot = stored.slot();
            ItemStack current = slot >= 0 ? inventory.getItem(slot) : null;
            if (slot >= 0 && (current == null || current.getType().isAir())) inventory.setItem(slot, stored.item());
            else rest.add(stored.item());
        }
        List<ItemStack> leftover = new ArrayList<>();
        for (ItemStack item : rest) leftover.addAll(inventory.addItem(item).values());
        if (grave.xp > 0) player.giveExp(grave.xp);

        if (!leftover.isEmpty()) {
            // не всё влезло: остаток остаётся в сундуке с тем же таймером
            grave.items.clear();
            for (ItemStack item : leftover) grave.items.add(new Grave.Stored(-1, item));
            grave.xp = 0;
            Msg.send(player, "Не всё поместилось. Освободите место и нажмите на сундук ещё раз.");
        } else {
            graves.remove(grave.id);
            grave.removeVisuals();
            Msg.send(player, "<green>Вы забрали все свои вещи!");
        }
        player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, 1f, 1f);
        save();
        player.saveData();
    }

    // ---------- команда /vanilresi ----------

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Команда только для игроков.");
            return true;
        }
        List<Grave> mine = own(player.getUniqueId());
        if (mine.isEmpty()) {
            Msg.send(player, "У вас нет сундуков смерти: время вышло или вещи уже забраны.");
            return true;
        }
        int number = 1; // 1 = самый свежий
        if (args.length > 0) {
            try {
                number = Integer.parseInt(args[0]);
            } catch (NumberFormatException ignored) {
                number = 0;
            }
        }
        if (number < 1 || number > mine.size()) {
            Msg.send(player, "Укажите номер от 1 до " + mine.size() + " (1 - последняя смерть).");
            return true;
        }
        long now = System.currentTimeMillis();
        long ready = cooldown.getOrDefault(player.getUniqueId(), 0L);
        if (now < ready) {
            Msg.send(player, "Подождите ещё " + ((ready - now) / 1000 + 1) + " сек.");
            return true;
        }
        Grave grave = mine.get(number - 1);
        World world = Bukkit.getWorld(grave.world);
        if (world == null) {
            Msg.send(player, "Мир с этим сундуком сейчас не загружен.");
            return true;
        }
        cooldown.put(player.getUniqueId(), now + plugin.getConfig().getInt("graves.teleport-cooldown-seconds", 10) * 1000L);

        Location target = new Location(world, grave.x, grave.y, grave.z);
        world.getChunkAtAsync(target).thenAccept(chunk -> {
            if (!player.isOnline() || player.isDead()) return;
            Location safe = findSafe(target);
            player.teleportAsync(safe).thenAccept(ok -> {
                if (!ok) {
                    Msg.send(player, "Телепортация не удалась, попробуйте ещё раз.");
                    return;
                }
                int protect = plugin.getConfig().getInt("graves.teleport-protection-seconds", 7);
                if (protect > 0) protectedUntil.put(player.getUniqueId(), System.currentTimeMillis() + protect * 1000L);
                Msg.send(player, "Вы у места смерти. Нажмите на сундук! Осталось <yellow>" + Msg.time(grave.secondsLeft)
                        + (protect > 0 ? "</yellow>. Защита: " + protect + " сек." : "</yellow>."));
                if (mine.size() > 1) Msg.send(player, "Сундуков у вас: " + mine.size() + ". Другие: /vanilresi 2, 3...");
            });
        });
        return true;
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        Long until = protectedUntil.get(player.getUniqueId());
        if (until == null) return;
        if (System.currentTimeMillis() < until) event.setCancelled(true);
        else protectedUntil.remove(player.getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onAttack(EntityDamageByEntityEvent event) {
        // напал сам - защита пропадает (чтобы не абузить в PvP)
        Object attacker = event.getDamager() instanceof Projectile projectile ? projectile.getShooter() : event.getDamager();
        if (attacker instanceof Player player && !player.equals(event.getEntity())) {
            protectedUntil.remove(player.getUniqueId());
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        lastSafe.remove(event.getPlayer().getUniqueId());
        protectedUntil.remove(event.getPlayer().getUniqueId());
    }

    private Location findSafe(Location base) {
        for (int dy = 0; dy <= 4; dy++) {
            for (int dx = 0; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    for (int sign = -1; sign <= 1; sign += 2) {
                        Location candidate = base.clone().add(dx * sign, dy, dz);
                        // не выходим за пределы загруженного чанка
                        if (!candidate.getWorld().isChunkLoaded(candidate.getBlockX() >> 4, candidate.getBlockZ() >> 4)) continue;
                        if (isSafe(candidate)) return candidate;
                    }
                }
            }
        }
        return base;
    }

    private boolean isSafe(Location location) {
        Block feet = location.getBlock();
        Block below = feet.getRelative(0, -1, 0);
        Block head = feet.getRelative(0, 1, 0);
        return below.getType().isSolid() && below.getType() != Material.MAGMA_BLOCK
                && feet.isPassable() && head.isPassable() && !isHot(feet) && !isHot(head);
    }

    private boolean isHot(Block block) {
        Material type = block.getType();
        return type == Material.LAVA || type == Material.FIRE || type == Material.SOUL_FIRE;
    }

    // ---------- таймер и картинка ----------

    void tick() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (player.isDead() || player.getGameMode() == GameMode.SPECTATOR) continue;
            Location location = player.getLocation();
            if (isSafe(location)) lastSafe.put(player.getUniqueId(), location);
        }

        Iterator<Grave> iterator = graves.values().iterator();
        while (iterator.hasNext()) {
            Grave grave = iterator.next();
            World world = Bukkit.getWorld(grave.world);
            if (world == null) continue; // мир не загружен - таймер стоит

            grave.secondsLeft--;
            dirty = true;
            if (grave.secondsLeft <= 0) {
                grave.removeVisuals();
                iterator.remove();
                saveTimer = 100; // сохранить сразу
                Player owner = Bukkit.getPlayer(grave.owner);
                if (owner != null) Msg.send(owner, "<red>Время вышло: сундук с вещами исчез.");
                continue;
            }
            if (!world.isChunkLoaded((int) Math.floor(grave.x) >> 4, (int) Math.floor(grave.z) >> 4)) {
                grave.removeVisuals();
                continue;
            }
            if (grave.visuals.isEmpty() || !grave.visuals.stream().allMatch(Entity::isValid)) {
                spawnVisuals(grave);
            } else {
                for (Entity entity : grave.visuals) {
                    if (entity instanceof TextDisplay text) text.text(title(grave));
                }
            }
        }

        if (dirty && ++saveTimer >= 10) save();
    }

    private Component title(Grave grave) {
        String color = grave.secondsLeft <= 60 ? "<red>" : "<yellow>";
        return MiniMessage.miniMessage().deserialize(
                Msg.BRAND + "<newline><white>Инвентарь <aqua><name></aqua><newline>"
                        + color + "Исчезнет через " + Msg.time(grave.secondsLeft),
                Placeholder.unparsed("name", grave.ownerName));
    }

    private void spawnVisuals(Grave grave) {
        grave.removeVisuals();
        World world = Bukkit.getWorld(grave.world);
        if (world == null || !world.isChunkLoaded((int) Math.floor(grave.x) >> 4, (int) Math.floor(grave.z) >> 4)) return;
        Location base = new Location(world, grave.x, grave.y, grave.z);

        ItemDisplay chest = world.spawn(base.clone().add(0, 0.4, 0), ItemDisplay.class, display -> {
            display.setItemStack(new ItemStack(Material.CHEST));
            display.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
            var transform = display.getTransformation();
            transform.getScale().set(1.6f);
            display.setTransformation(transform);
            mark(display, grave);
        });
        TextDisplay text = world.spawn(base.clone().add(0, 1.2, 0), TextDisplay.class, display -> {
            display.text(title(grave));
            display.setBillboard(Display.Billboard.CENTER);
            display.setSeeThrough(true);
            mark(display, grave);
        });
        Interaction hitbox = world.spawn(base, Interaction.class, box -> {
            box.setInteractionWidth(1.0f);
            box.setInteractionHeight(1.0f);
            box.setResponsive(true);
            mark(box, grave);
        });
        grave.visuals.add(chest);
        grave.visuals.add(text);
        grave.visuals.add(hitbox);
    }

    private void mark(Entity entity, Grave grave) {
        entity.setPersistent(false);
        entity.getPersistentDataContainer().set(key, PersistentDataType.STRING, grave.id.toString());
    }

    // левый клик по сундуку: удар по Interaction не вызывает урон, ловим саму атаку
    @EventHandler
    public void onLeftClick(io.papermc.paper.event.player.PrePlayerAttackEntityEvent event) {
        Grave grave = graveOf(event.getAttacked());
        if (grave == null) return;
        event.setCancelled(true);
        claim(event.getPlayer(), grave);
    }

    private List<Grave> own(UUID owner) {
        List<Grave> result = new ArrayList<>();
        for (Grave grave : graves.values()) {
            if (grave.owner.equals(owner)) result.add(grave);
        }
        Collections.reverse(result); // свежие первыми
        return result;
    }

    // ---------- сохранение (переживает перезапуск) ----------

    private boolean save() {
        YamlConfiguration yaml = new YamlConfiguration();
        for (Grave grave : graves.values()) {
            ConfigurationSection section = yaml.createSection("graves." + grave.id);
            section.set("owner", grave.owner.toString());
            section.set("name", grave.ownerName);
            section.set("world", grave.world);
            section.set("x", grave.x);
            section.set("y", grave.y);
            section.set("z", grave.z);
            section.set("xp", grave.xp);
            section.set("seconds", grave.secondsLeft);
            List<String> items = new ArrayList<>();
            for (Grave.Stored stored : grave.items) {
                items.add(stored.slot() + ":" + Base64.getEncoder().encodeToString(stored.item().serializeAsBytes()));
            }
            section.set("items", items);
        }
        try {
            Files.createDirectories(plugin.getDataFolder().toPath());
            File temp = new File(plugin.getDataFolder(), "graves.yml.tmp");
            yaml.save(temp);
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            dirty = false;
            saveTimer = 0;
            return true;
        } catch (IOException e) {
            plugin.getLogger().severe("Не удалось сохранить graves.yml: " + e.getMessage());
            return false;
        }
    }

    private void load() {
        if (!file.exists()) return;
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(file);
        } catch (IOException | InvalidConfigurationException e) {
            plugin.getLogger().severe("graves.yml не читается: " + e.getMessage());
            backup();
            return;
        }
        ConfigurationSection all = yaml.getConfigurationSection("graves");
        if (all == null) return;
        boolean failed = false;
        for (String id : all.getKeys(false)) {
            try {
                ConfigurationSection s = Objects.requireNonNull(all.getConfigurationSection(id));
                Grave grave = new Grave(UUID.fromString(id), UUID.fromString(s.getString("owner", "")),
                        s.getString("name", "?"), s.getString("world", "world"),
                        s.getDouble("x"), s.getDouble("y"), s.getDouble("z"));
                grave.xp = s.getInt("xp");
                grave.secondsLeft = s.getInt("seconds");
                for (String line : s.getStringList("items")) {
                    int split = line.indexOf(':');
                    byte[] bytes = Base64.getDecoder().decode(line.substring(split + 1));
                    grave.items.add(new Grave.Stored(Integer.parseInt(line.substring(0, split)), ItemStack.deserializeBytes(bytes)));
                }
                graves.put(grave.id, grave);
            } catch (RuntimeException e) {
                failed = true;
                plugin.getLogger().severe("Повреждён сундук " + id + ": " + e.getMessage());
            }
        }
        if (failed) backup();
    }

    private void backup() {
        try {
            Files.copy(file.toPath(), new File(plugin.getDataFolder(), "graves-backup-" + System.currentTimeMillis() + ".yml").toPath());
        } catch (IOException e) {
            plugin.getLogger().severe("Не удалось сделать копию graves.yml: " + e.getMessage());
        }
    }

    void shutdown() {
        save();
        graves.values().forEach(Grave::removeVisuals);
    }
}
