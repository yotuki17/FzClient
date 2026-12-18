package dev.fzkc.fzhud.mixin;

import dev.fzkc.fzhud.chat.ChatHistory;
import dev.fzkc.fzhud.feature.HypixelLines;
import net.minecraft.client.gui.GuiNewChat;
import net.minecraft.util.IChatComponent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/**
 * Chat scrollback: vanilla throws away everything past the newest 100 lines. Keep the whole game session instead
 * (Chat → "さかのぼれるチャットの行数"), so you can scroll back up through what was said earlier.
 */
@Mixin(GuiNewChat.class)
public abstract class MixinGuiNewChat {

    @ModifyConstant(require = 0, method = "setChatLine", constant = @Constant(intValue = 100))
    private int fzhud$scrollback(int vanilla) {
        try {
            return ChatHistory.maxLines();
        } catch (Throwable t) {
            return vanilla;
        }
    }

    /**
     * Hypixel module: join, quit and countdown lines get their tidy look here, the last step before the chat box keeps
     * the line. The chat event and the game's "[CHAT]" log still have what the server sent.
     */
    @ModifyArg(require = 0, method = "printChatMessageWithOptionalDeletion", index = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiNewChat;setChatLine(Lnet/minecraft/util/IChatComponent;IIZ)V"))
    private IChatComponent fzhud$hypixelLine(IChatComponent line) {
        return HypixelLines.shown(line);
    }
}
