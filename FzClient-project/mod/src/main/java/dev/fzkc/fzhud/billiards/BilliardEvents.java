package dev.fzkc.fzhud.billiards;

import dev.fzkc.fzhud.billiards.client.BilliardHud;
import dev.fzkc.fzhud.billiards.client.BilliardInput;
import dev.fzkc.fzhud.billiards.client.BilliardRenderer;
import dev.fzkc.fzhud.billiards.client.BilliardSession;
import dev.fzkc.fzhud.billiards.net.BilliardInvites;
import net.minecraft.client.Minecraft;
import net.minecraftforge.client.event.MouseEvent;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.InputEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.network.FMLNetworkEvent;

/**
 * Billiards' events (one object on both buses): ticks, the table in the world, the HUD and invite box, the mouse
 * (power / cancel / no block use at the table), the Y / N keys, and leaving the server.
 */
public final class BilliardEvents {
    @SubscribeEvent
    public void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        BilliardSession.onClientTick();
        BilliardInput.onClientTick();
        BilliardInvites.tick();
    }

    @SubscribeEvent
    public void onRenderWorld(RenderWorldLastEvent event) {
        BilliardRenderer.onRenderWorld(event.partialTicks);
    }

    @SubscribeEvent
    public void onOverlay(RenderGameOverlayEvent.Post event) {
        if (event.type != RenderGameOverlayEvent.ElementType.ALL) return;
        BilliardHud.render(event.resolution);
        BilliardInvites.renderPopup(event.resolution);
    }

    @SubscribeEvent
    public void onMouse(MouseEvent event) {
        BilliardInput.onMouse(event);
    }

    @SubscribeEvent
    public void onKey(InputEvent.KeyInputEvent event) {
        BilliardInvites.onKey();
    }

    @SubscribeEvent
    public void onDisconnect(FMLNetworkEvent.ClientDisconnectionFromServerEvent event) {
        // comes on the network thread: the world's things are changed on the client thread
        Minecraft.getMinecraft().addScheduledTask(BilliardSession::onDisconnect);
    }
}
