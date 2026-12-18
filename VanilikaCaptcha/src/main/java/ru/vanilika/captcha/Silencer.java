package ru.vanilika.captcha;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.events.ListenerPriority;
import com.comphenix.protocol.events.PacketAdapter;
import com.comphenix.protocol.events.PacketEvent;
import com.comphenix.protocol.wrappers.WrappedChatComponent;
import org.bukkit.entity.Player;

/**
 * Пока игрок проходит капчу, ему не уходят сообщения сервера: чат, заголовки, подсказка над хотбаром.
 * Пропускаются только наши, они помечены невидимым знаком.
 * Если не получается скомпилировать, просто удалите этот файл и Hook.java подключение, плагин работает и без него.
 */
public final class Silencer extends PacketAdapter implements Hook {
    private final CaptchaManager manager;

    public Silencer(VanilikaCaptcha plugin, CaptchaManager manager) {
        super(plugin, ListenerPriority.HIGHEST,
                PacketType.Play.Server.SYSTEM_CHAT,
                PacketType.Play.Server.DISGUISED_CHAT,
                PacketType.Play.Server.SET_TITLE_TEXT,
                PacketType.Play.Server.SET_SUBTITLE_TEXT,
                PacketType.Play.Server.SET_ACTION_BAR_TEXT);
        this.manager = manager;
    }

    @Override
    public void onPacketSending(PacketEvent event) {
        Player player = event.getPlayer();
        if (player == null || !manager.isPending(player)) return;
        try {
            WrappedChatComponent comp = event.getPacket().getChatComponents().readSafely(0);
            if (comp != null) {
                String json = comp.getJson();
                if (json != null && (json.contains(VanilikaCaptcha.TAG) || json.contains("\\u200b"))) return;
            }
        } catch (Throwable ignored) {
        }
        event.setCancelled(true);
    }

    @Override
    public void register() {
        ProtocolLibrary.getProtocolManager().addPacketListener(this);
    }

    @Override
    public void unregister() {
        ProtocolLibrary.getProtocolManager().removePacketListeners(plugin);
    }
}
