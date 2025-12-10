package tpa.yoezequiel;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import com.mojang.brigadier.Command;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.Commands;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;

public class TPAMod implements ModInitializer {

    private static final int COLOR_RED = 0xFF5555;

    private static Component coloredMessage(String text, int color) {
        return Component.literal(text).setStyle(Style.EMPTY.withColor(TextColor.fromRgb(color)));
    }

    @Override
    public void onInitialize() {
        // Registrar comandos
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            dispatcher.register(
                    Commands.literal("tpa")
                            .then(Commands.argument("objetivo", EntityArgument.player())
                                    .executes(TPAMod::onTpaCommand))
            );

            dispatcher.register(
                    Commands.literal("tpaccept")
                            .executes(TPAMod::onTpAcceptCommand)
            );
        });

        // Registrar tick handler para gestionar delays y ejecutar teleports agendados
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            TPAHandler.onServerTick(server);
        });
    }

    private static int onTpaCommand(CommandContext<CommandSourceStack> ctx) {
        try {
            ServerPlayer senderAsPlayer = ctx.getSource().getPlayerOrException();
            ServerPlayer target = EntityArgument.getPlayer(ctx, "objetivo");
            TPARequestManager.enviarSolicitud(senderAsPlayer, target, ctx.getSource().getServer());
            return Command.SINGLE_SUCCESS;
        } catch (Exception e) {
            ctx.getSource().sendFailure(coloredMessage("✖ Comando disponible solo para jugadores en servidor.", COLOR_RED));
            return 0;
        }
    }

    private static int onTpAcceptCommand(CommandContext<CommandSourceStack> ctx) {
        try {
            ServerPlayer aceptador = ctx.getSource().getPlayerOrException();
            TPAHandler.aceptarTPA(aceptador, ctx.getSource().getServer());
            return Command.SINGLE_SUCCESS;
        } catch (Exception e) {
            ctx.getSource().sendFailure(coloredMessage("✖ Comando disponible solo para jugadores en servidor.", COLOR_RED));
            return 0;
        }
    }
}
