package ru.vanilika.captcha;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.map.MapView;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.time.Duration;
import java.util.Iterator;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Игрок получает в руку карту клада с цифрами и вводит их в чат.
 * Пока код не введён: игрок заморожен и неуязвим, не видит чат, а чужие сообщения до него не доходят.
 */
final class CaptchaManager implements Listener {
    static final class Session {
        final Player player;
        final long started = System.currentTimeMillis();
        long lastCode = System.currentTimeMillis();
        String code;
        byte[] pixels;
        int fails;
        int slot = -1;
        ItemStack stash;

        Session(Player player) {
            this.player = player;
        }
    }

    private final VanilikaCaptcha plugin;
    private final Store store;
    private final NamespacedKey mapKey;
    private final Random random = new Random();
    private final Map<UUID, Session> pending = new ConcurrentHashMap<>();
    private final Map<UUID, Component> heldJoin = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> wasInvulnerable = new ConcurrentHashMap<>();
    private MapView view;

    CaptchaManager(VanilikaCaptcha plugin, Store store) {
        this.plugin = plugin;
        this.store = store;
        this.mapKey = new NamespacedKey(plugin, "code_map");
        setupMap();
    }

    /** Одна карта на все проверки. Её номер запоминаем, чтобы не создавать новую при каждом запуске. */
    private void setupMap() {
        File f = new File(plugin.getDataFolder(), "map-id.txt");
        try {
            if (f.exists()) {
                int id = Integer.parseInt(java.nio.file.Files.readString(f.toPath()).trim());
                view = Bukkit.getMap(id);
            }
        } catch (Exception ignored) {
        }
        if (view == null) {
            view = Bukkit.createMap(Bukkit.getWorlds().get(0));
            try {
                plugin.getDataFolder().mkdirs();
                java.nio.file.Files.writeString(f.toPath(), String.valueOf(view.getId()));
            } catch (Exception e) {
                plugin.getLogger().warning("Не удалось запомнить номер карты: " + e.getMessage());
            }
        }
        new java.util.ArrayList<>(view.getRenderers()).forEach(view::removeRenderer);
        view.addRenderer(new CodeMap(this));
        view.setTrackingPosition(false);
        view.setUnlimitedTracking(false);
    }

    Session session(Player p) {
        return pending.get(p.getUniqueId());
    }

    boolean isPending(Player p) {
        return pending.containsKey(p.getUniqueId());
    }

    int pendingCount() {
        return pending.size();
    }

    private static Component tagged(String mini) {
        return VanilikaCaptcha.mm(VanilikaCaptcha.TAG + mini);
    }

    // ---------- карта в руке ----------

    private boolean isCodeMap(ItemStack it) {
        return it != null && it.getType() == Material.FILLED_MAP && it.hasItemMeta()
                && it.getItemMeta().getPersistentDataContainer().has(mapKey, PersistentDataType.BYTE);
    }

    private ItemStack makeMap() {
        ItemStack it = new ItemStack(Material.FILLED_MAP);
        MapMeta meta = (MapMeta) it.getItemMeta();
        meta.setMapView(view);
        meta.displayName(tagged("<gold><bold>Карта клада</bold> <yellow>— введи цифры в чат").decoration(TextDecoration.ITALIC, false));
        meta.getPersistentDataContainer().set(mapKey, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(meta);
        return it;
    }

    private void newCode(Session s) {
        int len = Math.max(3, Math.min(6, plugin.getConfig().getInt("code-length", 4)));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < len; i++) sb.append(random.nextInt(10));
        s.code = sb.toString();
        s.pixels = CodeMap.render(s.code, random);
        s.lastCode = System.currentTimeMillis();
    }

    private void giveMap(Session s) {
        Player p = s.player;
        PlayerInventory inv = p.getInventory();
        int slot = -1;
        for (int i = 0; i < 9; i++) {
            if (inv.getItem(i) == null) {
                slot = i;
                break;
            }
        }
        if (slot < 0) {
            slot = inv.getHeldItemSlot();
            s.stash = inv.getItem(slot);
        }
        s.slot = slot;
        inv.setItem(slot, makeMap());
        inv.setHeldItemSlot(slot);
        p.showTitle(Title.title(tagged("<gold>Карта клада"), tagged("<yellow>Введи цифры с карты в чат"),
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(4), Duration.ofMillis(500))));
    }

    /** Убирает карты и возвращает предмет, который стоял на её месте */
    private void takeBack(Player p, Session s) {
        PlayerInventory inv = p.getInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            if (isCodeMap(inv.getItem(i))) inv.setItem(i, null);
        }
        if (isCodeMap(p.getItemOnCursor())) p.setItemOnCursor(null);
        if (s != null && s.stash != null && s.slot >= 0 && inv.getItem(s.slot) == null) inv.setItem(s.slot, s.stash);
    }

    // ---------- начало ----------

    private String ipOf(Player p) {
        var addr = p.getAddress();
        return Store.hash(addr == null ? "unknown" : addr.getAddress().getHostAddress());
    }

    private org.bukkit.NamespacedKey invKey() {
        return new org.bukkit.NamespacedKey(plugin, "captcha_inv");
    }

    /** Если после сбоя у игрока остался наш флаг бессмертия - снимаем. */
    private void healInvulnerable(Player p) {
        var pdc = p.getPersistentDataContainer();
        if (pdc.has(invKey(), org.bukkit.persistence.PersistentDataType.BYTE)) {
            pdc.remove(invKey());
            if (!pending.containsKey(p.getUniqueId())) p.setInvulnerable(false);
        }
    }

    void begin(Player p) {
        healInvulnerable(p);
        takeBack(p, null); // на случай, если после сбоя остались наши карты
        if (p.hasPermission("vanilikacaptcha.bypass")) return;
        if (store.valid(p.getUniqueId(), ipOf(p))) return;
        if (pending.containsKey(p.getUniqueId())) return;
        Session s = new Session(p);
        newCode(s);
        pending.put(p.getUniqueId(), s);
        p.getPersistentDataContainer().set(invKey(), org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
        p.setInvulnerable(true);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && pending.get(p.getUniqueId()) == s) {
                giveMap(s);
                s.lastCode = System.currentTimeMillis();
            }
        }, 15L);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        begin(p);
        if (isPending(p) && plugin.getConfig().getBoolean("announce-join-after", true)) {
            Component msg = e.joinMessage();
            if (msg != null) heldJoin.put(p.getUniqueId(), msg);
            e.joinMessage(null);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        Session s = pending.remove(p.getUniqueId());
        if (s != null) {
            e.quitMessage(null);
            takeBack(p, s);
            restoreInvulnerable(p);
        }
        heldJoin.remove(p.getUniqueId());
    }

    private void restoreInvulnerable(Player p) {
        wasInvulnerable.remove(p.getUniqueId());
        p.getPersistentDataContainer().remove(invKey());
        // креатив и спектатор бессмертны сами по режиму, флаг тут ни при чём
        p.setInvulnerable(false);
    }

    // ---------- ввод кода ----------

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent e) {
        Player p = e.getPlayer();
        if (pending.containsKey(p.getUniqueId())) {
            e.setCancelled(true);
            String text = PlainTextComponentSerializer.plainText().serialize(e.message()).replaceAll("\\s+", "");
            Bukkit.getScheduler().runTask(plugin, () -> submit(p, text));
            return;
        }
        // сообщения игроков не видят те, кто ещё проходит капчу
        e.viewers().removeIf((Audience a) -> a instanceof Player v && pending.containsKey(v.getUniqueId()));
    }

    private void submit(Player p, String text) {
        Session s = pending.get(p.getUniqueId());
        if (s == null || !p.isOnline()) return;
        long minMs = plugin.getConfig().getLong("min-first-input-ms", 2500);
        boolean tooFast = System.currentTimeMillis() - s.lastCode < minMs;
        if (!tooFast && s.code.equals(text)) {
            pass(p, s);
            return;
        }
        s.fails++;
        p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.8f, 1.0f);
        if (s.fails >= plugin.getConfig().getInt("max-fails", 3)) {
            kick(p, "Проверка не пройдена. Зайдите снова и введите цифры с карты.");
            return;
        }
        newCode(s); // новая картинка
        p.sendActionBar(tagged("<red>Не то. Смотри на карту в руке: цифры поменялись"));
    }

    private void pass(Player p, Session s) {
        pending.remove(p.getUniqueId());
        takeBack(p, s);
        restoreInvulnerable(p);
        store.mark(p.getUniqueId(), ipOf(p));
        // чат всё время был закрыт; убираем то, что всё же накопилось
        int lines = Math.max(0, Math.min(300, plugin.getConfig().getInt("clear-chat-lines", 100)));
        Component blank = Component.space();
        for (int i = 0; i < lines; i++) p.sendMessage(blank);
        p.clearTitle();
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.4f);
        teleportToSpawn(p);
        VanilikaCaptcha.send(p, "<green>✔ Проверка пройдена. Приятной игры!");
        Component join = heldJoin.remove(p.getUniqueId());
        if (join != null) Bukkit.broadcast(join);
    }

    private void teleportToSpawn(Player p) {
        if (!plugin.getConfig().getBoolean("teleport-to-spawn", true)) return;
        String name = plugin.getConfig().getString("spawn-world", "");
        World w = name == null || name.isBlank() ? Bukkit.getWorlds().get(0) : Bukkit.getWorld(name);
        if (w == null) w = Bukkit.getWorlds().get(0);
        Location spawn = w.getSpawnLocation().add(0.5, 0, 0.5);
        spawn.setYaw(w.getSpawnLocation().getYaw());
        p.teleportAsync(spawn);
    }

    private void kick(Player p, String text) {
        Session s = pending.remove(p.getUniqueId());
        if (s != null) takeBack(p, s);
        restoreInvulnerable(p);
        heldJoin.remove(p.getUniqueId());
        p.kick(VanilikaCaptcha.mm("<red>" + text));
    }

    /** Раз в секунду: подсказка над хотбаром и выброс по времени */
    void tick() {
        long limit = plugin.getConfig().getLong("timeout-seconds", 90) * 1000L;
        long now = System.currentTimeMillis();
        Iterator<Session> it = pending.values().iterator();
        while (it.hasNext()) {
            Session s = it.next();
            Player p = s.player;
            if (!p.isOnline()) {
                it.remove();
                continue;
            }
            if (now - s.started > limit) {
                it.remove();
                takeBack(p, s);
                restoreInvulnerable(p);
                heldJoin.remove(p.getUniqueId());
                p.kick(VanilikaCaptcha.mm("<red>Время на проверку вышло. Зайдите снова."));
                continue;
            }
            if (s.slot >= 0) {
                if (!isCodeMap(p.getInventory().getItem(s.slot))) giveMap(s); // карту убрали, вернём
                p.sendActionBar(tagged("<yellow>Введи в чат цифры с карты в руке"));
            }
        }
    }

    void shutdown() {
        for (Session s : pending.values()) {
            takeBack(s.player, s);
            restoreInvulnerable(s.player);
        }
        pending.clear();
    }

    // ---------- ограничения, пока идёт проверка ----------

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        if (isPending(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onMove(PlayerMoveEvent e) {
        if (!isPending(e.getPlayer())) return;
        var from = e.getFrom();
        var to = e.getTo();
        if (to != null && (from.getX() != to.getX() || from.getY() != to.getY() || from.getZ() != to.getZ())) {
            e.setTo(from.clone().setDirection(to.getDirection()));
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onHeld(PlayerItemHeldEvent e) {
        if (isPending(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInventory(InventoryClickEvent e) {
        if (e.getWhoClicked() instanceof Player p && isPending(p)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(PlayerInteractEvent e) {
        if (isPending(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        if (isPending(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrop(PlayerDropItemEvent e) {
        if (isPending(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onSwap(PlayerSwapHandItemsEvent e) {
        if (isPending(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPickup(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p && isPending(p)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBreak(BlockBreakEvent e) {
        if (isPending(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlace(BlockPlaceEvent e) {
        if (isPending(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p && isPending(p)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onHit(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Player p && isPending(p)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onHunger(FoodLevelChangeEvent e) {
        if (e.getEntity() instanceof Player p && isPending(p)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onTarget(EntityTargetEvent e) {
        if (e.getTarget() instanceof Player p && isPending(p)) e.setCancelled(true);
    }
}
