package ru.vanilika.crowd;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.events.PacketContainer;
import com.comphenix.protocol.wrappers.EnumWrappers;
import com.comphenix.protocol.wrappers.PlayerInfoData;
import com.comphenix.protocol.wrappers.WrappedGameProfile;
import org.bukkit.entity.Player;

import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

/**
 * Строки в табе через ProtocolLib.
 * Если не соберётся: удалите TabPackets.java, плагин будет работать и без таба (боты только пишут в чат).
 */
public final class TabPackets implements TabSink {
    @Override
    public void add(Iterable<? extends Player> viewers, UUID id, String name, int latency) {
        PacketContainer packet = new PacketContainer(PacketType.Play.Server.PLAYER_INFO);
        packet.getPlayerInfoActions().write(0, EnumSet.of(
                EnumWrappers.PlayerInfoAction.ADD_PLAYER,
                EnumWrappers.PlayerInfoAction.UPDATE_LISTED,
                EnumWrappers.PlayerInfoAction.UPDATE_LATENCY,
                EnumWrappers.PlayerInfoAction.UPDATE_GAME_MODE));
        PlayerInfoData data = new PlayerInfoData(id, latency, true, EnumWrappers.NativeGameMode.SURVIVAL,
                new WrappedGameProfile(id, name), null);
        packet.getPlayerInfoDataLists().write(1, List.of(data));
        for (Player viewer : viewers) {
            try {
                ProtocolLibrary.getProtocolManager().sendServerPacket(viewer, packet);
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    public void remove(Iterable<? extends Player> viewers, UUID id) {
        PacketContainer packet = new PacketContainer(PacketType.Play.Server.PLAYER_INFO_REMOVE);
        packet.getUUIDLists().write(0, List.of(id));
        for (Player viewer : viewers) {
            try {
                ProtocolLibrary.getProtocolManager().sendServerPacket(viewer, packet);
            } catch (Exception ignored) {
            }
        }
    }
}
