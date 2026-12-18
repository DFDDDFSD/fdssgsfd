package ru.vanilika.core;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Trident;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntitySpawnEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Защита от лаг-машин, лимит мобов, чистка стрел и адаптивная дальность. */
final class Optimizer implements Listener {
    private record ChunkId(UUID world, long chunk) {}
    private record Distance(int view, int simulation) {}

    private final VanilikaCore plugin;
    private final Map<ChunkId, Integer> redstone = new HashMap<>();
    private final Map<UUID, Distance> original = new HashMap<>();
    private int tnt;
    private int seconds;

    private boolean mobEnabled, redstoneEnabled, tntEnabled;
    private int sameLimit, totalLimit, redstoneLimit, tntLimit;

    Optimizer(VanilikaCore plugin) {
        this.plugin = plugin;
        reload();
    }

    void reload() {
        restoreDistances();
        var c = plugin.getConfig();
        mobEnabled = c.getBoolean("mob-limit.enabled", true);
        sameLimit = c.getInt("mob-limit.per-chunk-same-type", 20);
        totalLimit = c.getInt("mob-limit.per-chunk-total", 50);
        redstoneEnabled = c.getBoolean("redstone-limit.enabled", true);
        redstoneLimit = c.getInt("redstone-limit.max-updates-per-chunk-per-second", 600);
        tntEnabled = c.getBoolean("tnt-limit.enabled", true);
        tntLimit = c.getInt("tnt-limit.max-primed-per-second", 80);
    }

    @EventHandler(ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent event) {
        if (!mobEnabled || !(event.getEntity() instanceof Mob)) return;
        // боссов, команды, плагины и постройку големов не трогаем
        switch (event.getSpawnReason()) {
            case NATURAL, SPAWNER, BREEDING, EGG, DISPENSE_EGG, NETHER_PORTAL, REINFORCEMENTS, SLIME_SPLIT -> { }
            default -> { return; }
        }
        Chunk chunk = event.getLocation().getChunk();
        int same = 0;
        int total = 0;
        for (Entity entity : chunk.getEntities()) {
            if (!(entity instanceof Mob)) continue;
            total++;
            if (entity.getType() == event.getEntityType()) same++;
        }
        if (same >= sameLimit || total >= totalLimit) event.setCancelled(true);
    }

    @EventHandler
    public void onRedstone(BlockRedstoneEvent event) {
        if (!redstoneEnabled || event.getNewCurrent() == event.getOldCurrent()) return;
        Block block = event.getBlock();
        ChunkId id = new ChunkId(block.getWorld().getUID(), Chunk.getChunkKey(block.getX() >> 4, block.getZ() >> 4));
        if (redstone.merge(id, 1, Integer::sum) > redstoneLimit) event.setNewCurrent(0);
    }

    @EventHandler(ignoreCancelled = true)
    public void onTnt(EntitySpawnEvent event) {
        if (tntEnabled && event.getEntity() instanceof TNTPrimed && ++tnt > tntLimit) event.setCancelled(true);
    }

    void tick() {
        redstone.clear();
        tnt = 0;
        seconds++;
        if (seconds % 15 == 0) cleanArrows();
        if (seconds % 30 == 0) adaptDistances();
    }

    private void cleanArrows() {
        if (!plugin.getConfig().getBoolean("arrow-cleanup.enabled", true)) return;
        int maxTicks = plugin.getConfig().getInt("arrow-cleanup.stuck-seconds", 60) * 20;
        for (World world : Bukkit.getWorlds()) {
            for (AbstractArrow arrow : world.getEntitiesByClass(AbstractArrow.class)) {
                if (arrow instanceof Trident) continue; // трезубцы не удаляем никогда
                if (arrow.isInBlock() && arrow.getTicksLived() > maxTicks) arrow.remove();
            }
        }
    }

    /** Сервер тяжело дышит - прорисовка на шаг меньше, отпустило - обратно. */
    private void adaptDistances() {
        var c = plugin.getConfig();
        if (!c.getBoolean("adaptive-distance.enabled", true)) return;
        double mspt = Bukkit.getAverageTickTime();
        int step;
        if (mspt > c.getDouble("adaptive-distance.high-mspt", 45)) step = -1;
        else if (mspt < c.getDouble("adaptive-distance.low-mspt", 30)) step = 1;
        else return;

        int minView = c.getInt("adaptive-distance.min-view-distance", 5);
        int minSim = c.getInt("adaptive-distance.min-simulation-distance", 4);
        for (World world : Bukkit.getWorlds()) {
            Distance base = original.computeIfAbsent(world.getUID(),
                    id -> new Distance(world.getViewDistance(), world.getSimulationDistance()));
            int view = clamp(world.getViewDistance() + step, Math.min(minView, base.view()), base.view());
            int sim = clamp(world.getSimulationDistance() + step, Math.min(minSim, base.simulation()), base.simulation());
            if (view != world.getViewDistance()) world.setViewDistance(view);
            if (sim != world.getSimulationDistance()) world.setSimulationDistance(sim);
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private void restoreDistances() {
        original.forEach((id, distance) -> {
            World world = Bukkit.getWorld(id);
            if (world == null) return;
            world.setViewDistance(distance.view());
            world.setSimulationDistance(distance.simulation());
        });
        original.clear();
    }

    void shutdown() { restoreDistances(); }
}
