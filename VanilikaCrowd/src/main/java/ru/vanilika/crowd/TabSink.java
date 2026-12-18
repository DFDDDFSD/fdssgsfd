package ru.vanilika.crowd;

import org.bukkit.entity.Player;

import java.util.UUID;

/** Показ виртуальных игроков в табе (нужен ProtocolLib; без него боты только пишут в чат) */
interface TabSink {
    void add(Iterable<? extends Player> viewers, UUID id, String name, int latency);

    void remove(Iterable<? extends Player> viewers, UUID id);
}
