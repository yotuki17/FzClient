package dev.fzkc.fzhud.feature;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.stats.Denick;
import dev.fzkc.fzhud.stats.DuelsTitle;
import dev.fzkc.fzhud.stats.Game;
import dev.fzkc.fzhud.stats.PlayerData;
import dev.fzkc.fzhud.stats.Stats;
import dev.fzkc.fzhud.stats.StatsApi;
import dev.fzkc.fzhud.util.Stamp;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraftforge.client.event.RenderLivingEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Levelhead: a line over each player's nametag on Hypixel with their Bed Wars star (Bed Wars lobby or game) or
 * Duels title (Duels lobby: overall, game: the mode's). Where there is nothing of that kind to show (main lobby,
 * other games, or a player with no star / title) the Hypixel network level is drawn instead ("何もないときは").
 * Only cached stats are drawn; once a second the players nearby are handed to the stats queue (StatsApi.prefetch:
 * cached, deduplicated, batched on Bordic).
 * Works with the FzClient nametags (drawn in their look) and the vanilla ones (Specials.Post is posted by both).
 */
public final class Levelhead {
    /** DevTest: act as if on Hypixel. */
    public static boolean devOn;

    private static final class Line {
        boolean built;
        /** What the text was built for: rebuilt only when one of these changes. */
        Game game;
        Game.Mode mode;
        boolean net;
        PlayerData data;
        String text = "";
        int lastSeen;
    }

    private static final Map<UUID, Line> LINES = new HashMap<>();
    private static Object linesWorld;
    private static int cleanedAt;
    private int ticks;

    /** Is a line drawn anywhere right now: on Hypixel, located, not a replay, and turned on. */
    private static boolean active() {
        if (!Modules.levelheadMod.enabled || !Modules.stats.enabled) return false;
        if (!devOn && !Stats.onHypixel()) return false;
        if (!Stats.located || Stats.replay) return false;
        return gameLine() != null || Modules.levelheadNetwork.get();
    }

    /** The game with a line of its own here (Bed Wars or Duels), else null (only the network level, if any). */
    private static Game gameLine() {
        Game g = Stats.current;
        return g == Game.BEDWARS || g == Game.DUELS ? g : null;
    }

    /** The UUID the stats are kept under: the real one for a denicked nick, null for NPCs and unknown nicks. */
    private static UUID statsId(EntityPlayer p) {
        UUID id = p.getUniqueID();
        if (id == null) return null;
        if (id.version() == 4 || p == Minecraft.getMinecraft().thePlayer) return id;
        if (id.version() == 1) {
            Denick.Real r = Denick.real(p.getName());
            return r == null ? null : r.id;
        }
        return null;
    }

    private static String build(Game g, PlayerData d, Game.Mode mode, boolean net) {
        if (d == null || d.nicked) return "";
        String t = "";
        if (g == Game.BEDWARS) {
            t = Game.levelheadBw(d.of(Game.BEDWARS));   // "Bed Wars Level: [523✫] / 1.70"; nothing without Bed Wars progress
        } else if (g == Game.DUELS) {
            t = DuelsTitle.of(d, mode);
        }
        if (!t.isEmpty()) return (g == Game.BEDWARS ? "§bBed Wars Level: " : "§bDuels Title: ") + t;
        return net ? network(d) : "";
    }

    /** "Hypixel Level: 256" from the network exp, "" when the source did not give it. */
    public static String network(PlayerData d) {
        Long exp = d == null ? null : d.networkExp();
        if (exp == null) return "";
        return "§bHypixel Level: §e" + (long) Math.floor(PlayerData.networkLevel(exp));
    }

    /** The text for this player, rebuilt only when the stats, game or mode change ("" = no line). */
    private static String text(EntityPlayer p) {
        if (!active()) return "";
        Game g = gameLine();
        boolean net = Modules.levelheadNetwork.get();
        UUID id = statsId(p);
        if (id == null) return "";
        Minecraft mc = Minecraft.getMinecraft();
        int now = Stamp.ticks;
        if (mc.theWorld != linesWorld) {
            LINES.clear();
            linesWorld = mc.theWorld;
        }
        if (now - cleanedAt >= 200 || now < cleanedAt) {
            cleanedAt = now;
            LINES.values().removeIf(l -> now - l.lastSeen > 100);
        }
        Line l = LINES.get(id);
        if (l == null) {
            l = new Line();
            LINES.put(id, l);
        }
        l.lastSeen = now;
        Game.Mode mode = Stats.lobby ? null : Stats.mode;
        PlayerData d = StatsApi.peek(id);
        if (!l.built || l.data != d || l.game != g || l.mode != mode || l.net != net) {
            l.built = true;
            l.data = d;
            l.game = g;
            l.mode = mode;
            l.net = net;
            l.text = build(g, d, mode, net);
        }
        return l.text;
    }

    /** Is the player's own name drawn (the levelhead line goes above it)? */
    private static boolean nameShown(EntityPlayer p, boolean self) {
        if (self) return Modules.nametags.enabled && Nametags.canRender(p);   // vanilla never draws your own name
        return Nametags.canRender(p);
    }

    /** Where the line goes above the name's position (y + height + 0.5), or -1 when it is not drawn. */
    private static float offset(EntityPlayer p, double distSq) {
        if (p.isSneaking() || distSq >= 64 * 64) return -1f;
        Minecraft mc = Minecraft.getMinecraft();
        boolean self = p == mc.thePlayer;
        if (self) {
            if (!Modules.levelheadSelf.get() || mc.gameSettings.thirdPersonView == 0 || Nametags.inInventory || !Minecraft.isGuiEnabled()
                    || p.isInvisibleToPlayer(mc.thePlayer)) return -1f;
            // without a name drawn, the line takes the name's place
            if (!nameShown(p, true)) return 0f;
        } else if (!nameShown(p, false)) {
            return -1f;
        }
        return Nametags.belowLift(p, distSq) + Nametags.lineStep();
    }

    /** For the cheat mark (AntiCheat): how much higher it goes because a levelhead line is drawn for p. */
    public static float lift(EntityPlayer p, double distSq) {
        if (!active() || offset(p, distSq) < 0f) return 0f;
        return text(p).isEmpty() ? 0f : Nametags.lineStep();
    }

    @SubscribeEvent
    @SuppressWarnings("rawtypes")
    public void onSpecialsPost(RenderLivingEvent.Specials.Post e) {
        if (!(e.entity instanceof EntityPlayer) || !active()) return;
        EntityPlayer p = (EntityPlayer) e.entity;
        Minecraft mc = Minecraft.getMinecraft();
        RenderManager rm = mc.getRenderManager();
        if (rm.livingPlayer == null) return;
        double distSq = p == rm.livingPlayer ? 0 : p.getDistanceSqToEntity(rm.livingPlayer);
        float off = offset(p, distSq);
        if (off < 0f) return;
        String text = text(p);
        if (text.isEmpty()) return;
        double baseY = e.y - (p.isChild() ? p.height / 2.0 : 0.0) + off;
        if (Modules.nametags.enabled) Nametags.line(p, text, e.x, baseY, e.z);
        else vanilla(mc, rm, p, text, e.x, baseY, e.z);
    }

    /** A vanilla-looking nametag line (25 % black box, see-through text then normal text). */
    private static void vanilla(Minecraft mc, RenderManager rm, EntityPlayer p, String text, double x, double y, double z) {
        FontRenderer fr = mc.fontRendererObj;
        float scale = 0.02666667f;
        int half = fr.getStringWidth(text) / 2;
        GlStateManager.pushMatrix();
        GlStateManager.translate((float) x, (float) y + p.height + 0.5f, (float) z);
        GL11.glNormal3f(0f, 1f, 0f);
        GlStateManager.rotate(-rm.playerViewY, 0f, 1f, 0f);
        GlStateManager.rotate(rm.playerViewX * (mc.gameSettings.thirdPersonView == 2 ? -1f : 1f), 1f, 0f, 0f);
        GlStateManager.scale(-scale, -scale, scale);
        GlStateManager.disableLighting();
        GlStateManager.depthMask(false);
        GlStateManager.disableDepth();
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);
        GlStateManager.disableTexture2D();
        Tessellator tes = Tessellator.getInstance();
        WorldRenderer wr = tes.getWorldRenderer();
        wr.begin(7, DefaultVertexFormats.POSITION_COLOR);
        wr.pos(-half - 1, -1, 0).color(0f, 0f, 0f, 0.25f).endVertex();
        wr.pos(-half - 1, 8, 0).color(0f, 0f, 0f, 0.25f).endVertex();
        wr.pos(half + 1, 8, 0).color(0f, 0f, 0f, 0.25f).endVertex();
        wr.pos(half + 1, -1, 0).color(0f, 0f, 0f, 0.25f).endVertex();
        tes.draw();
        GlStateManager.enableTexture2D();
        fr.drawString(text, -half, 0, 0x20FFFFFF);
        GlStateManager.enableDepth();
        GlStateManager.depthMask(true);
        fr.drawString(text, -half, 0, 0xFFFFFFFF);
        GlStateManager.enableLighting();
        GlStateManager.disableBlend();
        GlStateManager.color(1f, 1f, 1f, 1f);
        GlStateManager.popMatrix();
    }

    /**
     * Once a second: hand the nearest players who can get a line (and you, with "自分にも") to the stats queue.
     * Cached ones cost nothing. In lobbies the fetch is quiet (Bordic batches only, no key requests, no history):
     * those are mostly strangers, and the key budget and the history are kept for the players you play against.
     * Elsewhere (main lobby, other games: the network level only) it is quiet too; where the stats tab list already
     * fetches everyone, only denicked players are left (the tab list fetches the nick's UUID, not the real one's).
     * Once a minute, quiet copies of players long gone are dropped from the cache (StatsApi.evictQuiet).
     */
    @SubscribeEvent
    public void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        if (++ticks % 1200 == 0) StatsApi.evictQuiet();
        if (ticks % 20 != 0) return;
        prefetchNear(Stats.tabActive());
    }

    private static void prefetchNear(boolean tab) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.theWorld == null || mc.thePlayer == null || !active()) return;
        boolean gameLine = gameLine() != null;
        boolean onlyDenicked = !gameLine && tab;   // the tab list keeps the others loaded already
        boolean quiet = Stats.lobby || !gameLine;
        // lobbies are crowded and change all the time: only the nearest few there (and wherever only the level shows)
        int cap = quiet ? 20 : 40;
        List<EntityPlayer> near = new ArrayList<>();
        for (EntityPlayer p : mc.theWorld.playerEntities) {
            if (p == mc.thePlayer) {
                if (!Modules.levelheadSelf.get()) continue;
            } else if (p.getDistanceSqToEntity(mc.thePlayer) >= 64 * 64 || p.isInvisibleToPlayer(mc.thePlayer)
                    || !Nametags.canRender(p)) {
                continue;   // never gets a line: spectators, bots, hidden names, players over the lobby limit
            }
            near.add(p);
        }
        if (near.size() > cap) {
            final EntityPlayer me = mc.thePlayer;
            near.sort((a, b) -> Double.compare(a.getDistanceSqToEntity(me), b.getDistanceSqToEntity(me)));
        }
        List<UUID> ids = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (EntityPlayer p : near) {
            UUID id = statsId(p);
            if (id == null || ids.contains(id) || onlyDenicked && id.equals(p.getUniqueID())) continue;
            ids.add(id);
            Denick.Real r = id.equals(p.getUniqueID()) ? null : Denick.real(p.getName());
            names.add(r != null ? r.name : p.getName());
            if (ids.size() >= cap) break;
        }
        if (ids.isEmpty()) return;
        if (quiet) StatsApi.prefetchQuiet(ids, names);
        else StatsApi.prefetch(ids, names);
    }

    // ---------------------------------------------------------------- DevTest

    /** DevTest: one round of onTick's prefetch, as if the stats tab list were fetching (tab) or not. */
    public static void devPrefetch(boolean tab) { prefetchNear(tab); }

    /** The line's text for this player right now ("" = none), as drawn. */
    public static String devText(EntityPlayer p) {
        Minecraft mc = Minecraft.getMinecraft();
        RenderManager rm = mc.getRenderManager();
        double distSq = rm.livingPlayer == null || p == rm.livingPlayer ? 0 : p.getDistanceSqToEntity(rm.livingPlayer);
        if (!active() || offset(p, distSq) < 0f) return "";
        return text(p);
    }
}
