package ru.vanilika.core;

import org.bukkit.entity.Entity;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Данные одного сундука смерти. */
final class Grave {
    /** slot = -1, если у предмета не было своего слота. */
    record Stored(int slot, ItemStack item) {}

    final UUID id;
    final UUID owner;
    final String ownerName;
    final String world;
    final double x, y, z;
    final List<Stored> items = new ArrayList<>();
    int xp;
    int secondsLeft;

    // визуальные объекты, в мир не сохраняются
    final List<Entity> visuals = new ArrayList<>(3);

    Grave(UUID id, UUID owner, String ownerName, String world, double x, double y, double z) {
        this.id = id;
        this.owner = owner;
        this.ownerName = ownerName;
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
    }

    void removeVisuals() {
        visuals.forEach(Entity::remove);
        visuals.clear();
    }
}
