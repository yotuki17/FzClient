package dev.fzkc.fzhud.util;

import dev.fzkc.fzhud.Modules;
import com.mojang.authlib.GameProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityOtherPlayerMP;
import net.minecraft.entity.item.EntityArmorStand;
import net.minecraft.entity.monster.EntityZombie;
import net.minecraft.entity.passive.EntityPig;
import net.minecraft.scoreboard.ScorePlayerTeam;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.IChatComponent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.UUID;

/** Dev check (-Dfzclient.uitest=names): the names above armor stands (EntityNames) are the texts the game makes itself. */
public final class EntityNamesTest {
    private EntityNamesTest() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static int fails;

    private static void check(String what, boolean ok) {
        if (!ok) fails++;
        LOG.info("names " + (ok ? "PASS " : "FAIL ") + what);
    }

    public static void tick(Minecraft mc, int w) {
        if (w != 60) return;
        boolean before = Modules.optHolograms.get(), group = Modules.optimize.enabled;
        try {
            Modules.optimize.enabled = true;
            Modules.optHolograms.value = true;
            run(mc);
        } catch (Throwable t) {
            check("ran to the end: " + t, false);
        } finally {
            Modules.optHolograms.value = before;
            Modules.optimize.enabled = group;
        }
        LOG.info("names done fails=" + fails);
        mc.shutdown();
    }

    private static void run(Minecraft mc) {
        EntityArmorStand s = new EntityArmorStand(mc.theWorld);
        String[] fixed = {"", " ", "abc", "\u00a7a\u00a7lBED WARS", "\u00a7e\u00a7lCLICK TO PLAY\u00a7r", "\u00a7r", "\u00a7", "x\u00a7",
                "\u65e5\u672c\u8a9e\u306e\u6587\u5b57", "\u00a7k123", "%s %1$s", "a\nb", "{\"text\":\"a\"}"};
        int same = 0, all = 0, kept = 0;
        String wrong = null;
        Random r = new Random(5);
        for (int i = 0; i < 3000; i++) {
            String name;
            if (i < fixed.length) name = fixed[i];
            else {
                StringBuilder sb = new StringBuilder();
                for (int n = r.nextInt(30); n > 0; n--) {
                    int k = r.nextInt(10);
                    if (k == 0) sb.append(EnumChatFormatting.values()[r.nextInt(EnumChatFormatting.values().length)]);
                    else if (k == 1) sb.append((char) (0x3040 + r.nextInt(0x60)));
                    else sb.append((char) (32 + r.nextInt(95)));
                }
                name = sb.toString();
            }
            s.setCustomNameTag(name);
            for (int again = 0; again < 2; again++) {
                all++;
                IChatComponent mine = EntityNames.of(s);
                if (mine instanceof EntityNames.Name) kept++;
                String a = mine.getFormattedText(), b = s.getDisplayName().getFormattedText();
                if (a.equals(b) && mine.getUnformattedText().equals(s.getDisplayName().getUnformattedText())) same++;
                else if (wrong == null) wrong = "'" + a + "' instead of '" + b + "'";
            }
        }
        check(same + " of " + all + " names are the game's own" + (wrong == null ? "" : ": " + wrong), same == all);
        check(kept + " of them kept", kept == all);
        check("the same object while the name stays", EntityNames.of(s) == EntityNames.of(s));
        s.setCustomNameTag("one");
        IChatComponent one = EntityNames.of(s);
        s.setCustomNameTag("two");
        check("a new name at once", EntityNames.of(s) != one && EntityNames.of(s).getFormattedText().startsWith("two"));
        players(mc);
        EntityPig pig = new EntityPig(mc.theWorld);
        pig.setCustomNameTag("\u00a7dpig");
        EntityZombie zombie = new EntityZombie(mc.theWorld);
        check("other mobs and players the game's way", !(EntityNames.of(pig) instanceof EntityNames.Name)
                && !(EntityNames.of(zombie) instanceof EntityNames.Name));
        Modules.optHolograms.value = Modules.optFont.value = false;
        check("switched off: the game's way", !(EntityNames.of(s) instanceof EntityNames.Name) && !(EntityNames.of(mc.thePlayer) instanceof EntityNames.Name));
        Modules.optHolograms.value = Modules.optFont.value = true;
    }

    /** Players with teams (colours, prefixes) and with prefixes of other mods; the time one name takes. */
    private static void players(Minecraft mc) {
        Scoreboard board = mc.theWorld.getScoreboard();
        List<EntityOtherPlayerMP> all = new ArrayList<EntityOtherPlayerMP>();
        for (int i = 0; i < 100; i++) {
            EntityOtherPlayerMP p = new EntityOtherPlayerMP(mc.theWorld, new GameProfile(new UUID(7, i), "Name" + i));
            if (i % 3 != 0) {
                ScorePlayerTeam t = board.createTeam("fzt" + i);
                t.setNamePrefix("\u00a7" + "0123456789abcdef".charAt(i % 16) + (i % 2 == 0 ? "[MVP\u00a7c+\u00a7b] " : ""));
                t.setNameSuffix(i % 5 == 0 ? "\u00a77 [x]" : "");
                board.addPlayerToTeam(p.getName(), t.getRegisteredName());
            }
            if (i % 7 == 0) p.addPrefix(new ChatComponentText("\u00a7d* "));
            if (i % 11 == 0) p.addSuffix(new ChatComponentText(" <3"));
            all.add(p);
        }
        int same = 0, kept = 0;
        for (EntityOtherPlayerMP p : all) {
            IChatComponent mine = EntityNames.of(p), own = p.getDisplayName();
            if (mine.getFormattedText().equals(own.getFormattedText()) && mine.getUnformattedText().equals(own.getUnformattedText())) same++;
            if (mine instanceof EntityNames.Name && EntityNames.of(p) == mine) kept++;
        }
        check(same + " of " + all.size() + " players' names are the game's own, " + kept + " kept for the tick", same == all.size() && kept == all.size());
        EntityOtherPlayerMP one = all.get(1);
        String before = EntityNames.of(one).getFormattedText();
        board.getTeam("fzt1").setNamePrefix("\u00a7k#");
        Stamp.ticks++;
        check("a new team colour is there in the next tick", !before.equals(EntityNames.of(one).getFormattedText())
                && EntityNames.of(one).getFormattedText().equals(one.getDisplayName().getFormattedText()));
        long own = 0, mine = 0;
        int chars = 0;
        for (int r = 0; r < 400; r++) {
            long a = System.nanoTime();
            for (EntityOtherPlayerMP p : all) chars += p.getDisplayName().getFormattedText().length();
            long b = System.nanoTime();
            for (EntityOtherPlayerMP p : all) chars += EntityNames.of(p).getFormattedText().length();
            if (r >= 200) {
                own += b - a;
                mine += System.nanoTime() - b;
            }
        }
        LOG.info(String.format(Locale.ROOT, "names time: a player's name %.2f us, kept %.3f us (%d)", own / 200 / 100 / 1e3, mine / 200 / 100 / 1e3, chars));
        for (int i = 0; i < 100; i++) if (i % 3 != 0) board.removeTeam(board.getTeam("fzt" + i));
    }
}
