package dev.fzkc.fzhud.billiards.client;

import dev.fzkc.fzhud.billiards.game.BilliardGame;
import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.util.MovementInput;
import net.minecraft.util.Vec3;
import net.minecraftforge.client.event.MouseEvent;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

/**
 * Aim by turning your head, hold the use key (right click) near the table to take aim, scroll for power, let go to
 * shoot; left click puts the cue down. Only while billiards is allowed here and a table exists: anywhere else every
 * method returns at once, so it can never hold back the game's own input.
 */
public final class BilliardInput {
    private BilliardInput() {}

    private static final double REACH = 3.0;
    static int chargeTicks;
    static double aimPower = 0.5;
    private static boolean wasUseDown;

    static boolean isCharging() {
        return chargeTicks > 0;
    }

    /** Dev checks: aiming now, and whether the movement keys are held back. */
    public static boolean chargingNow() {
        return chargeTicks > 0;
    }

    public static boolean frozen(EntityPlayerSP p) {
        return p != null && p.movementInput instanceof FrozenInput;
    }

    static float power() {
        return (float) aimPower;
    }

    /** Puts the cue down (message = action bar text, null = quietly) and gives the movement keys back. */
    static void cancel(String message) {
        boolean was = chargeTicks > 0;
        chargeTicks = 0;
        wasUseDown = false;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer != null) unlock(mc.thePlayer);
        if (was && message != null) BilliardSession.actionBar(message);
        if (was) BilliardSession.clearAim();
    }

    static boolean isNearTable(EntityPlayerSP player, double distance) {
        if (BilliardSession.game == null) return false;
        double lx = player.posX - BilliardSession.originX;
        double lz = player.posZ - BilliardSession.originZ;
        double dx = Math.max(0.0, Math.max(-lx, lx - 6.0));
        double dz = Math.max(0.0, Math.max(-lz, lz - 3.0));
        return dx * dx + dz * dz < distance * distance && Math.abs(player.posY + 1.0 - BilliardSession.originY) < 3.0;
    }

    static double[] lookPointOnTable(EntityPlayerSP player, float partialTick) {
        Vec3 eye = player.getPositionEyes(partialTick);
        Vec3 look = player.getLook(partialTick);
        if (look.yCoord > -0.001) return null;
        double t = (BilliardSession.originY - eye.yCoord) / look.yCoord;
        if (t < 0.0 || t > 8.0) return null;
        double x = eye.xCoord + look.xCoord * t - BilliardSession.originX;
        double z = eye.zCoord + look.zCoord * t - BilliardSession.originZ;
        if (x < -0.5 || x > 6.5 || z < -0.5 || z > 3.5) return null;
        return new double[]{x, z};
    }

    private static boolean live() {
        return BilliardSession.game != null && BilliardGate.allowed();
    }

    public static void onMouse(MouseEvent event) {
        Minecraft mc = Minecraft.getMinecraft();
        EntityPlayerSP player = mc.thePlayer;
        if (player == null || mc.currentScreen != null || !live()) return;
        if (event.button == 0 && event.buttonstate && chargeTicks > 0) {
            event.setCanceled(true);
            cancel("§7" + Lang.t("構えるのをやめました（打っていません）"));
            return;
        }
        if (event.button == 1 && event.buttonstate && isNearTable(player, REACH)) {
            event.setCanceled(true);   // no block placing / item use at the table
            return;
        }
        if (event.dwheel != 0 && chargeTicks > 0) {
            event.setCanceled(true);
            aimPower += event.dwheel > 0 ? 0.05 : -0.05;
            aimPower = Math.max(0.05, Math.min(1.0, Math.round(aimPower * 20.0) / 20.0));
        }
    }

    /** Dev check: 1 = the use key is held, 0 = not, -1 = the real key. */
    public static volatile int devUseKey = -1;

    private static boolean useKeyDown(Minecraft mc) {
        if (devUseKey >= 0) return devUseKey == 1;
        int code = mc.gameSettings.keyBindUseItem.getKeyCode();
        if (code < 0) return Mouse.isButtonDown(code + 100);
        return code > 0 && Keyboard.isKeyDown(code);
    }

    public static void onClientTick() {
        Minecraft mc = Minecraft.getMinecraft();
        EntityPlayerSP player = mc.thePlayer;
        if (player == null) return;
        if (!live()) {
            if (chargeTicks > 0 || player.movementInput instanceof FrozenInput) cancel(null);
            wasUseDown = false;
            return;
        }
        BilliardGame game = BilliardSession.game;
        if (chargeTicks > 0 && (mc.currentScreen != null || !isNearTable(player, REACH))) {
            cancel("§7" + Lang.t("構えるのをやめました（打っていません）"));
        }
        boolean down = useKeyDown(mc) && mc.currentScreen == null && isNearTable(player, REACH);
        if (down && !wasUseDown) {
            if (BilliardSession.canPlace()) {
                tryPlaceCueBall(player);
                chargeTicks = -1;
            } else {
                String reason = BilliardSession.whyICannotShoot(player);
                if (reason != null) {
                    BilliardSession.actionBar("§c" + reason);
                    chargeTicks = -1;
                } else {
                    chargeTicks = 1;
                    BilliardSession.actionBar("§e" + Lang.t("構えた！") + " §7" + Lang.t("離すと打つ ／ 左クリックでキャンセル"));
                    shareAim(player);
                }
            }
        } else if (down && chargeTicks > 0) {
            ++chargeTicks;
            shareAim(player);
        } else if (!down && wasUseDown) {
            if (chargeTicks > 0 && game.getState() != BilliardGame.State.MOVING) {
                Vec3 look = player.getLookVec();
                BilliardSession.humanShoot(look.xCoord, look.zCoord, aimPower);
            }
            chargeTicks = 0;
        }
        wasUseDown = down;
        if (chargeTicks > 0) lock(player);
        else unlock(player);
    }

    private static void shareAim(EntityPlayerSP player) {
        Vec3 look = player.getLookVec();
        double len = Math.sqrt(look.xCoord * look.xCoord + look.zCoord * look.zCoord);
        if (len < 1.0E-4) return;
        BilliardSession.shareAim(look.xCoord / len, look.zCoord / len, aimPower);
    }

    private static void tryPlaceCueBall(EntityPlayerSP player) {
        double[] p = lookPointOnTable(player, 1.0f);
        if (p == null || !BilliardSession.game.isValidCuePlace(p[0], p[1])) {
            BilliardSession.actionBar("§c" + Lang.t("ここには置けません") + " §7" + Lang.t("（台の上の、球と重ならない場所を右クリック）"));
            return;
        }
        BilliardSession.humanPlace(p[0], p[1]);
    }

    private static void lock(EntityPlayerSP player) {
        if (!(player.movementInput instanceof FrozenInput) && player.movementInput != null) {
            player.movementInput = new FrozenInput(player.movementInput);
        }
    }

    private static void unlock(EntityPlayerSP player) {
        if (player.movementInput instanceof FrozenInput) player.movementInput = ((FrozenInput) player.movementInput).inner;
    }

    /** While aiming: standing still (sneaking still works), the movement keys come back afterwards. */
    static final class FrozenInput extends MovementInput {
        final MovementInput inner;

        FrozenInput(MovementInput inner) {
            this.inner = inner;
        }

        @Override
        public void updatePlayerMoveState() {
            inner.updatePlayerMoveState();
            moveStrafe = 0.0f;
            moveForward = 0.0f;
            jump = false;
            sneak = inner.sneak;
        }
    }
}
