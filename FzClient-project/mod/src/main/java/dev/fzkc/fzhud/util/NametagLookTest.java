package dev.fzkc.fzhud.util;

import com.mojang.authlib.GameProfile;
import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.gui.SettingsScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityOtherPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.scoreboard.IScoreObjectiveCriteria;
import net.minecraft.scoreboard.ScoreObjective;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.util.BlockPos;
import net.minecraft.util.MathHelper;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Dev check (-Dfzclient.uitest=nametaglook): pictures of nametags in each look (latest, custom, vanilla = module off):
 * standing, sneaking and behind a wall, without and with a below-name score line, then your own in F5 and the settings
 * page. Players and wall exist only on the client; settings are changed in memory and put back.
 */
public final class NametagLookTest {
    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static final String[] LOOK = {"latest", "custom", "vanilla"};
    private static final List<EntityOtherPlayerMP> players = new ArrayList<EntityOtherPlayerMP>();
    private static boolean oldOn, oldSelf, oldBg;
    private static int oldStyle, oldLang;
    private static float yaw;

    /** -Dfzclient.ntfancy=1: also a coloured custom look, a block in the hand, stained glass before the last player, by day. */
    private static final boolean FANCY = System.getProperty("fzclient.ntfancy") != null;

    private NametagLookTest() {}

    private static void look(int i) {
        if (FANCY) {   // colours, border and a filled box in the custom look
            Modules.tagBorder.value = true;
            Modules.tagBgColor.rgb = 0x2040FF;
            Modules.tagOpacity.value = 60;
            Modules.tagShadow.value = true;
        }
        Modules.nametags.enabled = i < 2;
        Modules.tagStyle.index = i == 1 ? 1 : 0;
    }

    private static void shot(Minecraft mc, String name) {
        net.minecraft.util.ScreenShotHelper.saveScreenshot(mc.mcDataDir, "nt_" + name + ".png", mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        LOG.info("shot nt_" + name);
    }

    private static void setup(Minecraft mc) {
        oldOn = Modules.nametags.enabled;
        oldSelf = Modules.tagSelf.value;
        oldBg = Modules.optBgFps.value;
        oldStyle = Modules.tagStyle.index;
        oldLang = Modules.langChoice.index;
        Modules.optBgFps.value = false;
        Modules.langChoice.index = 0;
        mc.displayGuiScreen(null);
        mc.gameSettings.hideGUI = false;
        mc.gameSettings.thirdPersonView = 0;
        // the row stays inside your chunk (see the levelhead check)
        int cx = MathHelper.floor_double(mc.thePlayer.posX) >> 4, cz = MathHelper.floor_double(mc.thePlayer.posZ) >> 4;
        double px = mc.thePlayer.posX, py = mc.thePlayer.posY, pz = mc.thePlayer.posZ;
        boolean south = pz - cz * 16 < 8;
        double rowZ = south ? Math.min(cz * 16 + 14.5, pz + 6) : Math.max(cz * 16 + 1.5, pz - 6), midX = cx * 16 + 8.0;
        yaw = (float) Math.toDegrees(Math.atan2(-(midX - px), rowZ - pz));
        String[] names = {"Standing", "Sneaking", "WallStand", "WallSneak", "Odd"};
        for (int i = 0; i < names.length; i++) {
            double x = cx * 16 + 2.5 + i * 2.6;
            EntityOtherPlayerMP e = new EntityOtherPlayerMP(mc.theWorld, new GameProfile(new UUID(0x1234000000004000L | i, 0x8000000000AB0000L | i), names[i]));
            e.setPositionAndRotation(x, py, rowZ, yaw + 180f, 0f);
            e.rotationYawHead = yaw + 180f;
            e.setSneaking(i == 1 || i == 3);
            mc.theWorld.addEntityToWorld(971000 + i, e);
            players.add(e);
        }
        // a stone wall in front of the third and fourth player
        int wz = MathHelper.floor_double(rowZ + (south ? -1.5 : 1.5));
        int x0 = MathHelper.floor_double(players.get(2).posX - 1.2), x1 = MathHelper.floor_double(players.get(3).posX + 0.8);
        for (int x = x0; x <= x1; x++) for (int y = 0; y < 4; y++) {
            mc.theWorld.setBlockState(new BlockPos(x, MathHelper.floor_double(py) + y, wz), Blocks.stone.getDefaultState());
        }
        if (FANCY) {
            mc.thePlayer.inventory.mainInventory[mc.thePlayer.inventory.currentItem] = new net.minecraft.item.ItemStack(Blocks.gold_block);
            int gx = MathHelper.floor_double(players.get(4).posX);
            for (int x = gx - 1; x <= gx + 1; x++) for (int y = 0; y < 4; y++)
                mc.theWorld.setBlockState(new BlockPos(x, MathHelper.floor_double(py) + y, wz), Blocks.stained_glass.getStateFromMeta(1));
        }
    }

    public static void tick(Minecraft mc, int w) {
        if (FANCY) w -= 60;   // the first seconds of a world are not smooth
        if (w == 40) setup(mc);
        if (w < 40) return;
        if (FANCY) mc.theWorld.setWorldTime(6000);
        mc.thePlayer.rotationYaw = mc.thePlayer.prevRotationYaw = yaw;
        mc.thePlayer.rotationPitch = mc.thePlayer.prevRotationPitch = 0f;
        if (FANCY && w < 59) {   // looking up: the held block is in front of the first name
            look(1);
            mc.thePlayer.rotationPitch = mc.thePlayer.prevRotationPitch = -33f;
            if (w == 58) shot(mc, "hand");
            // blind: names further away than the fog are gone, with a shader pack too
            if (w == 40) mc.thePlayer.addPotionEffect(new net.minecraft.potion.PotionEffect(net.minecraft.potion.Potion.blindness.id, 400));
            if (w < 46) mc.thePlayer.rotationPitch = mc.thePlayer.prevRotationPitch = 0f;
            if (w == 44) shot(mc, "blind");
            if (w == 45) mc.thePlayer.removePotionEffect(net.minecraft.potion.Potion.blindness.id);
        }
        // three looks x (names only, score line), then F5 back and front
        for (int i = 0; i < 3; i++) {
            if (w == 60 + i * 20) look(i);
            if (w == 75 + i * 20) shot(mc, LOOK[i]);
            if (w == 130 + i * 20) look(i);
            if (w == 145 + i * 20) shot(mc, LOOK[i] + "_score");
        }
        if (w == 125) {
            Scoreboard sb = mc.theWorld.getScoreboard();
            ScoreObjective o = sb.getObjective("nttest");
            if (o == null) o = sb.addScoreObjective("nttest", IScoreObjectiveCriteria.DUMMY);
            o.setDisplayName("\u00a7c\u2764");
            sb.setObjectiveInDisplaySlot(2, o);
            for (EntityOtherPlayerMP e : players) sb.getValueFromObjective(e.getName(), o).setScorePoints(20);
        }
        if (w == 195) {
            mc.theWorld.getScoreboard().setObjectiveInDisplaySlot(2, null);
            for (EntityOtherPlayerMP e : players) mc.theWorld.removeEntityFromWorld(e.getEntityId());
            look(0);
            Modules.tagSelf.value = true;
            mc.gameSettings.thirdPersonView = 1;
        }
        if (w == 210) shot(mc, "self_back");
        if (w == 211) mc.gameSettings.thirdPersonView = 2;
        if (w == 225) shot(mc, "self_front");
        if (w == 226) {
            mc.gameSettings.thirdPersonView = 0;
            SettingsScreen s = SettingsScreen.devOpen("nametags", null);
            if (s != null) mc.displayGuiScreen(s);
            else LOG.info("nametaglook FAIL no settings page");
        }
        if (w == 245) shot(mc, "settings");
        if (w == 247) {
            Modules.nametags.enabled = oldOn;
            Modules.tagSelf.value = oldSelf;
            Modules.optBgFps.value = oldBg;
            Modules.tagStyle.index = oldStyle;
            Modules.langChoice.index = oldLang;
            mc.displayGuiScreen(null);
            dev.fzkc.fzhud.Config.save();   // closing the settings page may have saved the test values
            LOG.info("nametaglook done");
            mc.shutdown();
        }
    }
}
