package tpa.yoezequiel;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Maneja la aceptación, pagos, cooldowns y ejecución de teleporte en ticks.
 * Incluye animaciones de ritual místico durante el tiempo de espera.
 */

public class TPAHandler {

    // Pendientes de teletransportar: key = acceptor UUID, value = PendingTPA
    private static final Map<UUID, PendingTPA> agenda = new ConcurrentHashMap<>();

    // Cooldowns por jugador (last teleport timestamp en ticks del servidor)
    private static final Map<UUID, Long> lastTeleportTick = new ConcurrentHashMap<>();

    // Config (segundos)
    private static final int DELAY_SAME_WORLD = 7;
    private static final int DELAY_CROSS_DIMENSION = 15;
    private static final int COOLDOWN_SAME_WORLD = 2 * 60; // 2 minutos
    private static final int COOLDOWN_CROSS_DIMENSION = 5 * 60; // 5 minutos

    // Costes
    private static final int COST_SAME_WORLD_PEARLS = 1;
    private static final int COST_CROSS_DIM_PEARLS_OR_EYES = 16;

    // ============== COLORES PARA MENSAJES ==============
    private static final int COLOR_GOLD = 0xFFAA00;
    private static final int COLOR_GREEN = 0x55FF55;
    private static final int COLOR_AQUA = 0x55FFFF;
    private static final int COLOR_RED = 0xFF5555;
    private static final int COLOR_LIGHT_PURPLE = 0xFF55FF;
    private static final int COLOR_DARK_PURPLE = 0xAA00AA;
    private static final int COLOR_YELLOW = 0xFFFF55;

    // ============== MENSAJES CON COLORES ==============
    private static Component coloredMessage(String text, int color) {
        return Component.literal(text).setStyle(Style.EMPTY.withColor(TextColor.fromRgb(color)));
    }

    private static Component gradientMessage(String prefix, int prefixColor, String suffix, int suffixColor) {
        return Component.literal(prefix).setStyle(Style.EMPTY.withColor(TextColor.fromRgb(prefixColor)))
                .append(Component.literal(suffix).setStyle(Style.EMPTY.withColor(TextColor.fromRgb(suffixColor))));
    }

    // Called by /tpaccept
    public static void aceptarTPA(ServerPlayer aceptador, MinecraftServer server) {
        ServerPlayer solicitante = TPARequestManager.obtenerSolicitante(aceptador);
        if (solicitante == null) {
            aceptador.sendSystemMessage(coloredMessage("✖ No tienes solicitudes pendientes.", COLOR_RED));
            return;
        }

        // Comprueba cooldowns (último teleporte)
        long ticksNow = server.getTickCount();
        if (isOnCooldown(aceptador.getUUID(), solicitante.getUUID(), ticksNow)) {
            long s = remainingCooldownSeconds(aceptador.getUUID(), solicitante.getUUID(), ticksNow);
            aceptador.sendSystemMessage(coloredMessage("⏳ Ese jugador está en cooldown: " + s + "s", COLOR_YELLOW));
            return;
        }

        boolean differentDimension = !aceptador.level().dimension().equals(solicitante.level().dimension());

        int costePearls = differentDimension ? COST_CROSS_DIM_PEARLS_OR_EYES : COST_SAME_WORLD_PEARLS;
        int costeEyes = differentDimension ? COST_CROSS_DIM_PEARLS_OR_EYES : 1;

        // Decide quién paga: primero solicitante si tiene recursos.
        PaymentResult payer = attemptPaymentPriority(solicitante, aceptador, costePearls, costeEyes);

        if (!payer.paid) {
            aceptador.sendSystemMessage(coloredMessage("✖ Nadie tiene recursos suficientes para aceptar el TPA.", COLOR_RED));
            return;
        }

        // Si se pagó con ojo -> teletransporte inmediato y sin cooldowns aplicados.
        if (payer.usedEye) {
            aceptador.sendSystemMessage(coloredMessage("👁 ¡Ojo del Fin usado! Teletransporte instantáneo...", COLOR_LIGHT_PURPLE));
            solicitante.sendSystemMessage(coloredMessage("👁 ¡Teletransporte instantáneo activado!", COLOR_LIGHT_PURPLE));
            ejecutarTPInmediato(aceptador, solicitante, server, true, differentDimension);
        } else {
            // Pagado con perlas: aplicamos delay según dimensión
            int delaySeconds = differentDimension ? DELAY_CROSS_DIMENSION : DELAY_SAME_WORLD;
            scheduleTeleport(aceptador, solicitante, server, delaySeconds, differentDimension);
            
            if (differentDimension) {
                aceptador.sendSystemMessage(coloredMessage("🌀 ¡Ritual interdimensional iniciado! Teletransporte en " + delaySeconds + "s...", COLOR_DARK_PURPLE));
                solicitante.sendSystemMessage(coloredMessage("🌀 ¡Ritual interdimensional iniciado! Teletransporte en " + delaySeconds + "s...", COLOR_DARK_PURPLE));
            } else {
                aceptador.sendSystemMessage(coloredMessage("✦ ¡Ritual arcano iniciado! Teletransporte en " + delaySeconds + "s...", COLOR_AQUA));
                solicitante.sendSystemMessage(coloredMessage("✦ ¡Ritual arcano iniciado! Teletransporte en " + delaySeconds + "s...", COLOR_AQUA));
            }
        }

        // eliminar la solicitud
        TPARequestManager.eliminarSolicitud(aceptador);
    }

    // Intenta pagar: prioridad solicitante -> aceptador. Prioridad de ítem: ojo (para eliminar cooldown) -> perla
    private static PaymentResult attemptPaymentPriority(ServerPlayer solicitante, ServerPlayer aceptador, int costePearls, int costeEyes) {
        // primero comprobamos solicitante
        if (countItem(solicitante, Items.ENDER_EYE) >= costeEyes) {
            removeItem(solicitante, Items.ENDER_EYE, costeEyes);
            return new PaymentResult(true, true, solicitante.getUUID());
        }
        if (countItem(solicitante, Items.ENDER_PEARL) >= costePearls) {
            removeItem(solicitante, Items.ENDER_PEARL, costePearls);
            return new PaymentResult(true, false, solicitante.getUUID());
        }

        // luego aceptador
        if (countItem(aceptador, Items.ENDER_EYE) >= costeEyes) {
            removeItem(aceptador, Items.ENDER_EYE, costeEyes);
            return new PaymentResult(true, true, aceptador.getUUID());
        }
        if (countItem(aceptador, Items.ENDER_PEARL) >= costePearls) {
            removeItem(aceptador, Items.ENDER_PEARL, costePearls);
            return new PaymentResult(true, false, aceptador.getUUID());
        }

        return new PaymentResult(false, false, null);
    }

    private static int countItem(ServerPlayer p, net.minecraft.world.item.Item item) {
        int count = 0;
        for (int i = 0; i < p.getInventory().items.size(); i++) {
            ItemStack s = p.getInventory().items.get(i);
            if (!s.isEmpty() && s.getItem() == item) count += s.getCount();
        }
        return count;
    }

    private static void removeItem(ServerPlayer p, net.minecraft.world.item.Item item, int amount) {
        int remaining = amount;
        for (int i = 0; i < p.getInventory().items.size() && remaining > 0; i++) {
            ItemStack s = p.getInventory().items.get(i);
            if (!s.isEmpty() && s.getItem() == item) {
                int remove = Math.min(remaining, s.getCount());
                s.shrink(remove);
                remaining -= remove;
            }
        }
        p.containerMenu.broadcastChanges();
    }

    // Teletransporte inmediato (por ejemplo si se pagó con ojo -> quita cooldowns)
    private static void ejecutarTPInmediato(ServerPlayer aceptador, ServerPlayer solicitante, MinecraftServer server, boolean clearCooldowns, boolean differentDimension) {
        teleportPlayers(aceptador, solicitante, differentDimension, server);
        long tickNow = server.getTickCount();
        if (clearCooldowns) {
            lastTeleportTick.remove(aceptador.getUUID());
            lastTeleportTick.remove(solicitante.getUUID());
        } else {
            lastTeleportTick.put(aceptador.getUUID(), tickNow);
            lastTeleportTick.put(solicitante.getUUID(), tickNow);
        }
    }

    // Agenda un teletransporte (para delays pagados con perla)
    private static void scheduleTeleport(ServerPlayer aceptador, ServerPlayer solicitante, MinecraftServer server, int delaySeconds, boolean differentDimension) {
        long executeAtTick = server.getTickCount() + delaySeconds * 20L;
        long startTick = server.getTickCount();
        PendingTPA p = new PendingTPA(aceptador.getUUID(), solicitante.getUUID(), executeAtTick, differentDimension, startTick, delaySeconds);
        agenda.put(aceptador.getUUID(), p);
    }

    // Server tick: revisar agenda y ejecutar animaciones de ritual
    public static void onServerTick(MinecraftServer server) {
        long now = server.getTickCount();
        List<UUID> toRun = new ArrayList<>();
        
        for (Map.Entry<UUID, PendingTPA> e : agenda.entrySet()) {
            PendingTPA p = e.getValue();
            
            // Si ya es hora de ejecutar
            if (p.executeAtTick <= now) {
                toRun.add(e.getKey());
            } else {
                // Ejecutar animaciones de ritual mientras esperamos
                ServerPlayer aceptador = server.getPlayerList().getPlayer(p.acceptor);
                ServerPlayer solicitante = server.getPlayerList().getPlayer(p.requester);
                
                if (aceptador != null && solicitante != null) {
                    long ticksElapsed = now - p.startTick;
                    animarRitual(solicitante, ticksElapsed, p.crossDim, now, p.delaySeconds);
                }
            }
        }

        for (UUID k : toRun) {
            PendingTPA p = agenda.remove(k);
            if (p == null) continue;
            ServerPlayer aceptador = server.getPlayerList().getPlayer(p.acceptor);
            ServerPlayer solicitante = server.getPlayerList().getPlayer(p.requester);
            if (aceptador == null || solicitante == null) {
                continue;
            }
            // Ejecutar teletransporte y aplicar cooldowns
            teleportPlayers(aceptador, solicitante, p.crossDim, server);
            lastTeleportTick.put(aceptador.getUUID(), now);
            lastTeleportTick.put(solicitante.getUUID(), now);
            
            // Mensaje de éxito
            aceptador.sendSystemMessage(coloredMessage("✔ ¡Teletransporte completado!", COLOR_GREEN));
            solicitante.sendSystemMessage(coloredMessage("✔ ¡Has sido teletransportado!", COLOR_GREEN));
        }
    }

    // ============== ANIMACIONES DE RITUAL MÍSTICO ==============
    private static void animarRitual(ServerPlayer jugador, long ticksElapsed, boolean crossDim, long currentTick, int totalDelaySeconds) {
        ServerLevel world = jugador.serverLevel();
        double x = jugador.getX();
        double y = jugador.getY();
        double z = jugador.getZ();
        
        // Calcular progreso (0.0 a 1.0)
        double progress = (double) ticksElapsed / (totalDelaySeconds * 20.0);
        
        // Animación cada 2 ticks para no sobrecargar
        if (currentTick % 2 != 0) return;
        
        if (crossDim) {
            // ====== RITUAL INTERDIMENSIONAL (más intenso y oscuro) ======
            animarRitualInterdimensional(world, x, y, z, ticksElapsed, progress, currentTick);
        } else {
            // ====== RITUAL MISMO MUNDO (más suave y luminoso) ======
            animarRitualMismoMundo(world, x, y, z, ticksElapsed, progress, currentTick);
        }
        
        // Sonido de "latido mágico" cada segundo
        if (currentTick % 20 == 0) {
            if (crossDim) {
                world.playSound(null, jugador.blockPosition(), SoundEvents.BEACON_AMBIENT, SoundSource.PLAYERS, 0.8f, 0.5f);
                world.playSound(null, jugador.blockPosition(), SoundEvents.ENDER_EYE_DEATH, SoundSource.PLAYERS, 0.3f, 0.8f);
            } else {
                world.playSound(null, jugador.blockPosition(), SoundEvents.BEACON_AMBIENT, SoundSource.PLAYERS, 0.5f, 1.2f);
                world.playSound(null, jugador.blockPosition(), SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, 0.2f, 0.5f);
            }
        }
    }
    
    private static void animarRitualInterdimensional(ServerLevel world, double x, double y, double z, long ticksElapsed, double progress, long currentTick) {
        double time = ticksElapsed * 0.1;
        double radius = 1.5 + progress * 0.5; // El círculo crece con el tiempo
        int particleCount = (int) (8 + progress * 8); // Más partículas con el tiempo
        
        // Círculo de partículas en el suelo (End Portal / Dragon Breath)
        for (int i = 0; i < 16; i++) {
            double angle = (Math.PI * 2 * i / 16) + time * 0.5;
            double px = x + Math.cos(angle) * radius;
            double pz = z + Math.sin(angle) * radius;
            world.sendParticles(ParticleTypes.DRAGON_BREATH, px, y + 0.1, pz, 1, 0, 0, 0, 0.02);
        }
        
        // Partículas girando alrededor del jugador (espiral ascendente)
        for (int i = 0; i < particleCount; i++) {
            double spiralAngle = time * 2 + (Math.PI * 2 * i / particleCount);
            double spiralRadius = 0.8 + Math.sin(time) * 0.2;
            double spiralY = (i / (double) particleCount) * 2.5;
            double px = x + Math.cos(spiralAngle) * spiralRadius;
            double pz = z + Math.sin(spiralAngle) * spiralRadius;
            world.sendParticles(ParticleTypes.REVERSE_PORTAL, px, y + spiralY, pz, 1, 0, 0, 0, 0.01);
        }
        
        // Efecto de "carga arcana" - partículas convergiendo hacia el centro
        if (currentTick % 4 == 0) {
            for (int i = 0; i < 6; i++) {
                double angle = Math.random() * Math.PI * 2;
                double dist = 2.0 + Math.random();
                double px = x + Math.cos(angle) * dist;
                double pz = z + Math.sin(angle) * dist;
                double py = y + 1 + Math.random() * 0.5;
                // Las partículas van hacia el centro
                world.sendParticles(ParticleTypes.WITCH, px, py, pz, 1, 
                    (x - px) * 0.1, (y + 1 - py) * 0.1, (z - pz) * 0.1, 0.1);
            }
        }
        
        // Portal particles en el centro (intensidad basada en progreso)
        int centerParticles = (int) (5 + progress * 15);
        world.sendParticles(ParticleTypes.PORTAL, x, y + 1, z, centerParticles, 0.3, 0.5, 0.3, 0.5);
        
        // End Rod particles para efecto místico
        if (currentTick % 5 == 0) {
            world.sendParticles(ParticleTypes.END_ROD, x, y + 0.5 + Math.random() * 2, z, 2, 0.3, 0.3, 0.3, 0.01);
        }
    }
    
    private static void animarRitualMismoMundo(ServerLevel world, double x, double y, double z, long ticksElapsed, double progress, long currentTick) {
        double time = ticksElapsed * 0.15;
        double radius = 1.2 + progress * 0.3;
        int particleCount = (int) (6 + progress * 6);
        
        // Círculo de partículas en el suelo (Enchant / Soul)
        for (int i = 0; i < 12; i++) {
            double angle = (Math.PI * 2 * i / 12) + time * 0.3;
            double px = x + Math.cos(angle) * radius;
            double pz = z + Math.sin(angle) * radius;
            world.sendParticles(ParticleTypes.ENCHANT, px, y + 0.2, pz, 1, 0, 0.1, 0, 0.01);
        }
        
        // Partículas girando alrededor del jugador (más suaves)
        for (int i = 0; i < particleCount; i++) {
            double spiralAngle = time * 1.5 + (Math.PI * 2 * i / particleCount);
            double spiralRadius = 0.6 + Math.sin(time * 0.5) * 0.15;
            double spiralY = (i / (double) particleCount) * 2.0;
            double px = x + Math.cos(spiralAngle) * spiralRadius;
            double pz = z + Math.sin(spiralAngle) * spiralRadius;
            world.sendParticles(ParticleTypes.ENCHANTED_HIT, px, y + spiralY, pz, 1, 0, 0, 0, 0);
        }
        
        // Efecto de "carga arcana" suave
        if (currentTick % 6 == 0) {
            for (int i = 0; i < 4; i++) {
                double angle = Math.random() * Math.PI * 2;
                double dist = 1.5 + Math.random() * 0.5;
                double px = x + Math.cos(angle) * dist;
                double pz = z + Math.sin(angle) * dist;
                double py = y + 0.5 + Math.random() * 1.5;
                world.sendParticles(ParticleTypes.INSTANT_EFFECT, px, py, pz, 1, 
                    (x - px) * 0.05, (y + 1 - py) * 0.05, (z - pz) * 0.05, 0.02);
            }
        }
        
        // Glow particles en el centro
        int centerParticles = (int) (3 + progress * 8);
        world.sendParticles(ParticleTypes.GLOW, x, y + 1, z, centerParticles, 0.2, 0.4, 0.2, 0.02);
        
        // Soul particles subiendo
        if (currentTick % 8 == 0) {
            world.sendParticles(ParticleTypes.SOUL, x, y + 0.2, z, 1, 0.2, 0, 0.2, 0.02);
        }
    }

    private static void teleportPlayers(ServerPlayer aceptador, ServerPlayer solicitante, boolean crossDim, MinecraftServer server) {
        ServerLevel targetWorld = aceptador.serverLevel();

        double x = aceptador.getX();
        double y = aceptador.getY();
        double z = aceptador.getZ();
        float yRot = aceptador.getYRot();
        float xRot = aceptador.getXRot();

        if (solicitante.level().dimension().equals(aceptador.level().dimension())) {
            solicitante.teleportTo(x, y, z);
        } else {
            ServerLevel destino = aceptador.serverLevel();
            solicitante.teleportTo(destino, x, y, z, Collections.emptySet(), yRot, xRot, true);
        }

        // Efectos finales de teletransporte
        efectosFinales(aceptador, crossDim);
        efectosFinales(solicitante, crossDim);
    }

    private static void efectosFinales(ServerPlayer p, boolean crossDim) {
        ServerLevel w = p.serverLevel();
        
        if (crossDim) {
            // Efectos más intensos para teletransporte interdimensional
            w.sendParticles(ParticleTypes.REVERSE_PORTAL, p.getX(), p.getY() + 1, p.getZ(), 100, 0.5, 1.0, 0.5, 0.3);
            w.sendParticles(ParticleTypes.DRAGON_BREATH, p.getX(), p.getY() + 0.5, p.getZ(), 50, 0.8, 0.5, 0.8, 0.05);
            w.sendParticles(ParticleTypes.END_ROD, p.getX(), p.getY() + 1, p.getZ(), 30, 0.5, 1.0, 0.5, 0.1);
            w.playSound(null, p.blockPosition(), SoundEvents.PORTAL_TRAVEL, SoundSource.PLAYERS, 1.0f, 0.8f);
            w.playSound(null, p.blockPosition(), SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 1.0f, 0.7f);
            w.playSound(null, p.blockPosition(), SoundEvents.END_PORTAL_SPAWN, SoundSource.PLAYERS, 0.5f, 1.5f);
        } else {
            // Efectos más suaves para mismo mundo
            w.sendParticles(ParticleTypes.PORTAL, p.getX(), p.getY() + 0.5, p.getZ(), 60, 0.4, 0.8, 0.4, 0.2);
            w.sendParticles(ParticleTypes.ENCHANT, p.getX(), p.getY() + 0.3, p.getZ(), 40, 0.3, 0.6, 0.3, 0.1);
            w.sendParticles(ParticleTypes.GLOW, p.getX(), p.getY() + 1, p.getZ(), 20, 0.3, 0.5, 0.3, 0.05);
            w.playSound(null, p.blockPosition(), SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.8f, 1.0f);
            w.playSound(null, p.blockPosition(), SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.3f, 1.5f);
        }
    }

    // Cooldown helpers
    private static boolean isOnCooldown(UUID a, UUID b, long nowTicks) {
        Long la = lastTeleportTick.get(a);
        Long lb = lastTeleportTick.get(b);
        if (la == null && lb == null) return false;

        long ref = Math.max(la == null ? 0L : la, lb == null ? 0L : lb);
        if (ref == 0L) return false;

        long cooldownTicksSame = COOLDOWN_SAME_WORLD * 20L;
        return (nowTicks - ref) < cooldownTicksSame;
    }

    private static long remainingCooldownSeconds(UUID a, UUID b, long nowTicks) {
        Long la = lastTeleportTick.get(a);
        Long lb = lastTeleportTick.get(b);
        long ref = Math.max(la == null ? 0L : la, lb == null ? 0L : lb);
        if (ref == 0L) return 0L;
        long cooldownTicksSame = COOLDOWN_SAME_WORLD * 20L;
        long remTicks = Math.max(0L, cooldownTicksSame - (nowTicks - ref));
        return remTicks / 20L;
    }

    private static class PendingTPA {
        UUID acceptor;
        UUID requester;
        long executeAtTick;
        boolean crossDim;
        long startTick;
        int delaySeconds;

        PendingTPA(UUID acceptor, UUID requester, long executeAtTick, boolean crossDim, long startTick, int delaySeconds) {
            this.acceptor = acceptor;
            this.requester = requester;
            this.executeAtTick = executeAtTick;
            this.crossDim = crossDim;
            this.startTick = startTick;
            this.delaySeconds = delaySeconds;
        }
    }

    private static class PaymentResult {
        boolean paid;
        boolean usedEye;
        UUID whoPaid;

        PaymentResult(boolean paid, boolean usedEye, UUID whoPaid) {
            this.paid = paid;
            this.usedEye = usedEye;
            this.whoPaid = whoPaid;
        }
    }
}
