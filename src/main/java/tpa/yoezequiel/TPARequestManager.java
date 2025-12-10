package tpa.yoezequiel;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Gestiona solicitudes TPA pendientes.
 */
public class TPARequestManager {

    // Mapa: target UUID -> requester UUID
    private static final Map<UUID, UUID> solicitudes = new ConcurrentHashMap<>();

    // Colores
    private static final int COLOR_GOLD = 0xFFAA00;
    private static final int COLOR_GREEN = 0x55FF55;
    private static final int COLOR_AQUA = 0x55FFFF;
    private static final int COLOR_RED = 0xFF5555;
    private static final int COLOR_YELLOW = 0xFFFF55;
    private static final int COLOR_WHITE = 0xFFFFFF;

    private static Component coloredMessage(String text, int color) {
        return Component.literal(text).setStyle(Style.EMPTY.withColor(TextColor.fromRgb(color)));
    }

    public static void enviarSolicitud(ServerPlayer sender, ServerPlayer target, MinecraftServer server) {
        if (sender.getUUID().equals(target.getUUID())) {
            sender.sendSystemMessage(coloredMessage("✖ No puedes enviar una solicitud TPA a ti mismo.", COLOR_RED));
            return;
        }

        solicitudes.put(target.getUUID(), sender.getUUID());

        // Mensaje para el receptor (target) - más llamativo
        target.sendSystemMessage(
            Component.literal("").append(coloredMessage("⚡ ", COLOR_YELLOW))
                .append(coloredMessage(sender.getScoreboardName(), COLOR_GOLD))
                .append(coloredMessage(" te ha enviado una solicitud TPA", COLOR_AQUA))
        );
        target.sendSystemMessage(coloredMessage("   Usa /tpaccept para aceptar", COLOR_GREEN));

        // Mensaje para el que envía
        sender.sendSystemMessage(
            Component.literal("").append(coloredMessage("✓ ", COLOR_GREEN))
                .append(coloredMessage("Solicitud enviada a ", COLOR_AQUA))
                .append(coloredMessage(target.getScoreboardName(), COLOR_GOLD))
        );
    }

    public static ServerPlayer obtenerSolicitante(ServerPlayer target) {
        UUID requesterId = solicitudes.get(target.getUUID());
        if (requesterId == null) return null;
        return target.getServer().getPlayerList().getPlayer(requesterId);
    }

    public static void eliminarSolicitud(ServerPlayer target) {
        solicitudes.remove(target.getUUID());
    }
}
