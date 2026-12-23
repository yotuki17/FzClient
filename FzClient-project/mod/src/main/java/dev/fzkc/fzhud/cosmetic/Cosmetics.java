package dev.fzkc.fzhud.cosmetic;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.integration.FzUsers;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.math.BigInteger;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * FzClient cosmetics: capes, auras and halos.
 * <ul>
 *   <li>What you wear comes from the Cosmetics page and is published to the FzClient server, so other FzClient
 *       users draw it on you. Publishing proves who you are the same way joining a server does (Mojang's session
 *       "join" check), so nobody can change what someone else wears.</li>
 *   <li>What the other FzClient players in your lobby wear is fetched from the same server.</li>
 *   <li>Nothing is drawn on invisible players.</li>
 * </ul>
 * Rendering: capes through the vanilla cape layer ({@link #cape}; the moving ones in {@link AnimatedCapes}),
 * auras in {@link AuraFx}.
 */
public final class Cosmetics {
    private static final Map<String, ResourceLocation> BUILTIN = new HashMap<String, ResourceLocation>();
    static {
        for (String id : new String[]{"fzclient", "aurora", "midnight", "sakura", "ocean", "ember", "galaxy", "neon", "royal", "rose"}) {
            BUILTIN.put(id, new ResourceLocation("fzclient", "textures/cosmetics/cape_" + id + ".png"));
        }
    }

    /** What the other FzClient players wear, by UUID. */
    private static final Map<UUID, Equip> others = new ConcurrentHashMap<UUID, Equip>();

    private static Thread thread;

    public Cosmetics() {}

    // ------------------------------------------------------------------ Discord link

    /**
     * Cosmetics are only for players whose Minecraft account is linked to Discord (the FzClient bot's
     * /fzclient-link + /fzlink, or the Discord button at the top of the launcher): the server refuses to store them
     * otherwise and only gives out those of linked players. Unlinked, your own are not drawn either, so what you
     * see is what the others see.
     */
    public static final int LINK_UNKNOWN = 0, LINK_YES = 1, LINK_NO = 2;
    /** The last answer the server gave (unknown until the first one; errors keep the last one)... */
    private static volatile int link = LINK_UNKNOWN;
    /** ...for this account (switching accounts in the game starts over at unknown)... */
    private static volatile UUID linkFor;
    /** ...and when it was set: an answer to a request sent before that is out of date and dropped. */
    private static volatile long linkAt;
    /** Asked for by the Cosmetics page: the loop asks the server once. */
    private static volatile boolean checkWanted;
    private static volatile long checkAskedAt;
    /** Just linked: publish what you wear again at once. */
    private static volatile boolean republish;

    /** Whether this account is linked to Discord, as far as the game knows. */
    public static int linkState() {
        if (TEST != null) return LINK_YES;           // the cosmetics check draws them in an offline test world
        Account a = account();
        return linkStateFor(a.id, a.offline);
    }

    /** linkState() for this account: offline = nothing to prove, so it can never be linked. */
    static int linkStateFor(UUID id, boolean offline) {
        if (offline || id == null) return LINK_NO;
        return id.equals(linkFor) ? link : LINK_UNKNOWN;
    }

    /** Your own cosmetics are drawn (linked, or not known yet / server unreachable: the last known state stays). */
    public static boolean allowed() {
        return linkState() != LINK_NO;
    }

    /** The server's answer for the account signed in now (a /fzlink that worked, or the dev check). */
    public static void setLinked(boolean yes) {
        answer(account().id, yes, System.currentTimeMillis());
    }

    /**
     * An answer from the server (/cos/set, /cos/linked, /profile, /link) for account who, to a request sent at
     * askedAt. Dropped when it is for another account than the one signed in now, or older than the last answer
     * (a /cos/linked still on its way must not undo a /fzlink that just worked).
     */
    public static void answer(UUID who, boolean yes, long askedAt) {
        answerFor(account(), who, yes, askedAt);
    }

    private static synchronized void answerFor(Account a, UUID who, boolean yes, long askedAt) {
        if (who == null || a.offline || !who.equals(a.id)) return;
        int was = who.equals(linkFor) ? link : LINK_UNKNOWN;
        if (who.equals(linkFor) && askedAt < linkAt) return;
        linkFor = who;
        link = yes ? LINK_YES : LINK_NO;
        linkAt = askedAt;
        if (yes && was == LINK_NO) republish = true;   // nothing was published while unlinked
    }

    /**
     * Developer check of the rules above with made-up accounts (no session, no network): each step's state, then
     * everything is put back. "0 2 2 1r 1 0 2" is right.
     */
    public static synchronized String linkSelfTest() {
        int link0 = link; UUID for0 = linkFor; long at0 = linkAt; boolean rep0 = republish;
        try {
            UUID a = new UUID(1, 1), b = new UUID(2, 2);
            Account onA = new Account(new Object(), a, false), offline = new Account(new Object(), a, true);
            linkFor = null; link = LINK_UNKNOWN; linkAt = 0; republish = false;
            StringBuilder s = new StringBuilder();
            s.append(linkStateFor(a, false));                                    // nothing known yet: 0
            answerFor(onA, a, false, 100); s.append(' ').append(linkStateFor(a, false));   // not linked: 2
            answerFor(onA, a, true, 50); s.append(' ').append(linkStateFor(a, false));     // older answer dropped: 2
            answerFor(onA, a, true, 200); s.append(' ').append(linkStateFor(a, false)).append(republish ? "r" : "");   // linked, publish again: 1r
            answerFor(onA, b, false, 300); s.append(' ').append(linkStateFor(a, false));   // answer for another account dropped: 1
            s.append(' ').append(linkStateFor(b, false));                        // switched to another account: 0
            answerFor(offline, a, true, 400); s.append(' ').append(linkStateFor(a, true)); // offline: always 2
            return s.toString();
        } finally {
            link = link0; linkFor = for0; linkAt = at0; republish = rep0;
        }
    }

    /** The Cosmetics page opened: ask the server again (at most once a minute, never for an offline account). */
    public static void requestCheck() {
        long now = System.currentTimeMillis();
        if (account().offline || now - checkAskedAt < 60000L) return;
        checkAskedAt = now;
        checkWanted = true;
    }

    /** The account signed in now (worked out once per session object: this is asked every frame). */
    private static final class Account {
        final Object session;
        final UUID id;
        final boolean offline;

        Account(Object session, UUID id, boolean offline) {
            this.session = session;
            this.id = id;
            this.offline = offline;
        }
    }

    private static volatile Account account = new Account(null, null, true);

    private static Account account() {
        try {
            Minecraft mc = Minecraft.getMinecraft();
            net.minecraft.util.Session s = mc == null ? null : mc.getSession();
            Account a = account;
            if (s == a.session) return a;
            com.mojang.authlib.GameProfile p = s == null ? null : s.getProfile();
            String token = s == null ? null : s.getToken();
            UUID id = p == null ? null : p.getId();
            a = new Account(s, id, id == null || token == null || token.length() < 20);
            account = a;
            return a;
        } catch (Throwable t) {
            return new Account(null, null, true);
        }
    }

    // ------------------------------------------------------------------ who wears what

    /** What you are wearing for real: what you picked, or nothing while not linked to Discord. */
    public static Equip worn() {
        return allowed() ? mine() : new Equip();
    }

    /** What you have picked on the Cosmetics page (also shown in its preview while not linked). */
    public static Equip mine() {
        Equip e = new Equip();
        if (!Modules.cosmetics.enabled) return e;
        e.cape = Equip.CAPES[clamp(Modules.cosCape.get(), Equip.CAPES.length)];
        e.aura = Equip.AURAS[clamp(Modules.cosAura.get(), Equip.AURAS.length)];
        e.halo = Equip.HALOS[clamp(Modules.cosHalo.get(), Equip.HALOS.length)];
        e.pet = Equip.PETS[clamp(Modules.cosPet.get(), Equip.PETS.length)];
        return e;
    }

    private static int clamp(int i, int n) {
        return i < 0 || i >= n ? 0 : i;
    }

    private static boolean isMe(EntityPlayer p) {
        Minecraft mc = Minecraft.getMinecraft();
        if (p == mc.thePlayer) return true;
        UUID me = account().id;   // cached per Session: getProfile() parses the UUID with a regex every call
        return me != null && me.equals(p.getUniqueID());
    }

    /**
     * Invisible: the invisible flag the server sends, or an Invisibility effect the client knows about (your own
     * potions always, other players' when the server sends their effects). Either way no cosmetics are drawn.
     */
    public static boolean invisible(EntityPlayer p) {
        try {
            return p.isInvisible() || p.isPotionActive(net.minecraft.potion.Potion.invisibility);
        } catch (Throwable t) {
            return p.isInvisible();
        }
    }

    /** What this player wears, or null for nothing. Never anything on invisible players. */
    public static Equip of(EntityPlayer p) {
        if (p == null) return null;
        // Cosmetics off: you wear nothing (mine() is empty) and others are not shown, so skip all the checks.
        if (!Modules.cosmetics.enabled) return null;
        if (invisible(p)) return null;
        if (isMe(p)) {
            Equip e = worn();
            return e.empty() ? null : e;
        }
        if (!Modules.cosmetics.enabled || !Modules.cosOthers.get() || !FzUsers.isUser(p.getUniqueID())) return null;
        return others.get(p.getUniqueID());
    }

    /** The texture of a built-in cape id (null for none, or {@link #capeComing}). */
    public static ResourceLocation capeTexture(String id) {
        ResourceLocation moving = AnimatedCapes.texture(id);   // the capes that move (brought up to date)
        // (still being read: nothing yet, instead of loading its picture a second time)
        return moving != null || capeComing(id) ? moving : BUILTIN.get(id);
    }

    /** Asked when there is no texture: this cape's picture is still being read, so no other cape should be shown instead. */
    public static boolean capeComing(String id) {
        return AnimatedCapes.has(id) && !AnimatedCapes.failed(id);
    }


    // ------------------------------------------------------------------ tick: layers, auras, sync

    @SubscribeEvent
    public void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        if (TEST != null) devTest();
        if (thread == null) {
            thread = new Thread(Cosmetics::loop, "FzClient-Cosmetics");
            thread.setDaemon(true);
            thread.start();
        }
    }

    // ------------------------------------------------------------------ developer check

    /** -Dfzclient.costest=<world folder>: opens the Cosmetics page (each tab), then the world, and saves screenshots. */
    private static final String TEST = System.getProperty("fzclient.costest");
    private static int testTicks;

    private static void devTest() {
        Minecraft mc = Minecraft.getMinecraft();
        int t = ++testTicks;
        net.minecraft.client.settings.KeyBinding fwd = mc.gameSettings.keyBindForward;
        if (t == 200) mc.displayGuiScreen(new dev.fzkc.fzhud.gui.CosmeticsScreen(null));
        if (t == 240 || t == 300 || t == 360) shot(mc, "costest_tab" + t);
        if (t == 250) dev.fzkc.fzhud.gui.CosmeticsScreen.devTab(1);
        // the aura tab's preview with two of the newer auras (the picked one is put back)
        if (t == 250) { testTabAuraBefore = Modules.cosAura.index; pickAura("raincloud"); }
        if (t == 285) shot(mc, "costest_tab_raincloud");
        if (t == 286) pickAura("runes");
        if (t == 301 && testTabAuraBefore >= 0) Modules.cosAura.index = testTabAuraBefore;
        if (t == 310) dev.fzkc.fzhud.gui.CosmeticsScreen.devTab(3);
        if (t == 370) {
            mc.displayGuiScreen(null);
            String folder = TEST;
            File saves = new File(mc.mcDataDir, "saves");
            File[] dirs = saves.listFiles();
            if (!new File(saves, folder).isDirectory() && dirs != null) {
                for (File d : dirs) if (new File(d, "level.dat").isFile()) folder = d.getName();
            }
            mc.launchIntegratedServer(folder, folder, null);
        }
        if (mc.thePlayer == null || t < 370) return;
        if (testWorldAt == 0) testWorldAt = t;
        int w = t - testWorldAt;
        if (w == 100) {
            mc.gameSettings.thirdPersonView = 1;
            mc.thePlayer.rotationPitch = 10f;
        }
        if (w == 140) shot(mc, "costest_back");
        if (w == 150) {
            net.minecraft.client.settings.KeyBinding.setKeyBindState(fwd.getKeyCode(), true);
            mc.thePlayer.setSprinting(true);
        }
        if (w > 150 && w < 200) mc.thePlayer.setSprinting(true);
        if (w == 175) shot(mc, "costest_run");
        if (w == 200) net.minecraft.client.settings.KeyBinding.setKeyBindState(fwd.getKeyCode(), false);
        if (w == 230) mc.gameSettings.thirdPersonView = 2;
        if (w == 260) shot(mc, "costest_front");
        if (w == 280) {
            mc.gameSettings.thirdPersonView = 1;
            mc.thePlayer.rotationPitch = 5f;
            mc.thePlayer.rotationYaw += 72f;
        }
        if (w == 320) shot(mc, "costest_side");
        // each animated cape from behind (the picked cape is put back afterwards)
        int n = AnimatedCapes.IDS.length;
        if (w >= 340 && w < 340 + n * 20) {
            int k = (w - 340) / 20, r = (w - 340) % 20;
            if (r == 0) {
                if (k == 0) { testCapeBefore = Modules.cosCape.index; mc.thePlayer.rotationYaw -= 72f; }
                for (int i = 0; i < Equip.CAPES.length; i++) if (Equip.CAPES[i].equals(AnimatedCapes.IDS[k])) Modules.cosCape.index = i;
            }
            if (r == 15) shot(mc, "costest_cape_" + AnimatedCapes.IDS[k]);
        }
        if (w == 340 + n * 20 && testCapeBefore >= 0) Modules.cosCape.index = testCapeBefore;
        // sneaking, seen from the side: the smooth cape next to the game's own one (they should sit the same)
        int sw = w - (340 + n * 20);
        if (sw == 10) {
            mc.thePlayer.rotationYaw += 90f;
            net.minecraft.client.settings.KeyBinding.setKeyBindState(mc.gameSettings.keyBindSneak.getKeyCode(), true);
        }
        if (sw == 35) shot(mc, "costest_sneak_smooth");
        if (sw == 40) testSmoothBefore = Modules.cosCapeSmooth.get() ? 1 : 0;
        if (sw == 40) Modules.cosCapeSmooth.value = false;
        if (sw == 60) shot(mc, "costest_sneak_vanilla");
        if (sw == 65) {
            if (testSmoothBefore >= 0) Modules.cosCapeSmooth.value = testSmoothBefore == 1;
            net.minecraft.client.settings.KeyBinding.setKeyBindState(mc.gameSettings.keyBindSneak.getKeyCode(), false);
        }
        // each of the newer auras from behind (the picked aura is put back afterwards)
        int aw = sw - 80, na = TEST_AURAS.length;
        if (aw >= 0 && aw < na * 40) {
            int k = aw / 40, r = aw % 40;
            if (r == 0) {
                if (k == 0) {
                    testAuraBefore = Modules.cosAura.index;
                    mc.thePlayer.rotationYaw -= 90f;
                    mc.thePlayer.rotationPitch = 12f;
                }
                pickAura(TEST_AURAS[k]);
            }
            if (r == 36) shot(mc, "costest_aura_" + TEST_AURAS[k]);
        }
        if (aw == na * 40 && testAuraBefore >= 0) Modules.cosAura.index = testAuraBefore;
        if (w == 5 && mc.thePlayer.getHealth() <= 0f) {   // the test world was saved with the player dead
            mc.thePlayer.respawnPlayer();
            mc.displayGuiScreen(null);
        }
        if (w == 30) {   // armor (client side), so the armor HUD draws too
            mc.thePlayer.inventory.armorInventory[3] = new net.minecraft.item.ItemStack(net.minecraft.init.Items.diamond_helmet);
            mc.thePlayer.inventory.armorInventory[2] = new net.minecraft.item.ItemStack(net.minecraft.init.Items.leather_chestplate);
            mc.thePlayer.inventory.armorInventory[1] = new net.minecraft.item.ItemStack(net.minecraft.init.Items.iron_leggings);
        }
        if (w == 40) mc.displayGuiScreen(new net.minecraft.client.gui.inventory.GuiInventory(mc.thePlayer));
        if (w == 80) shot(mc, "costest_inv");
        if (w == 90) mc.displayGuiScreen(null);
    }

    private static int testWorldAt, testCapeBefore = -1, testSmoothBefore = -1, testAuraBefore = -1;
    private static int testTabAuraBefore = -1;
    private static final String[] TEST_AURAS = {"enchant", "runes", "crit", "xp", "totem", "raincloud", "smoke"};

    private static void pickAura(String id) {
        for (int i = 0; i < Equip.AURAS.length; i++) if (Equip.AURAS[i].equals(id)) Modules.cosAura.index = i;
    }

    private static void shot(Minecraft mc, String name) {
        net.minecraft.util.ScreenShotHelper.saveScreenshot(mc.mcDataDir, name + ".png", mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
    }

    // ------------------------------------------------------------------ server

    private static void loop() {
        String sent = null;
        String changedTo = null;
        long changedAt = 0, fetchedAt = 0, failUntil = 0;
        Set<UUID> fetchedFor = new HashSet<UUID>();
        while (true) {
            try {
                Thread.sleep(1000L);
                long now = System.currentTimeMillis();
                Minecraft mc = Minecraft.getMinecraft();

                // ---- another account signed in (the game's account switcher): its own state, published anew
                Account acc = account();
                if (acc.session != loopSession) {
                    loopSession = acc.session;
                    sent = null;
                    failUntil = 0;
                }

                // ---- linked to Discord? (asked when the Cosmetics page opens, at most once a minute)
                if (checkWanted) {
                    checkWanted = false;
                    net.minecraft.util.Session s = mc.getSession();
                    long asked = System.currentTimeMillis();
                    try {
                        JsonObject r = proven(s, "/cos/linked", new JsonObject());
                        if (r != null && r.has("linked")) answer(idOf(s), r.get("linked").getAsBoolean(), asked);
                    } catch (Throwable ex) {
                        // no internet / server down: the last known state stays
                    }
                }
                if (republish) {   // just linked (/fzlink or a check): publish at once
                    republish = false;
                    sent = null;
                    failUntil = 0;
                }

                // ---- publish what you wear (2 s after the last change, so slider drags send once). The first one
                // at start also tells whether this account is linked; while it is not, nothing is sent (the server
                // would refuse it) until a check or /fzlink says it is.
                Equip e = mine();
                String want = e.toJson().toString();
                if (!want.equals(changedTo)) {
                    changedTo = want;
                    changedAt = now;
                }
                if (linkState() != LINK_NO && !want.equals(sent) && now - changedAt > 2000L && now > failUntil) {
                    net.minecraft.util.Session s = mc.getSession();
                    long asked = System.currentTimeMillis();
                    try {
                        JsonObject r = publish(s, e);
                        boolean ok = r != null && r.has("ok") && r.get("ok").getAsBoolean();
                        // stored = cosmetics work (a server from before the link rule says nothing about it)
                        if (r != null && r.has("linked")) answer(idOf(s), r.get("linked").getAsBoolean(), asked);
                        else if (ok) answer(idOf(s), true, asked);
                        if (ok) {
                            sent = want;
                            note("Cosmetics: published what you wear");
                        } else if (r != null && r.has("error") && "not linked".equals(r.get("error").getAsString())) {
                            answer(idOf(s), false, asked);
                            note("Cosmetics: this account is not linked to Discord");
                        } else {
                            failUntil = now + 60000L;
                            note("Cosmetics: could not publish: " + (r == null ? "no answer (offline account?)" : r));
                        }
                    } catch (Throwable ex) {
                        failUntil = now + 60000L;   // offline account, no internet, server down: try again later
                        note("Cosmetics: could not publish: " + ex);
                    }
                }

                // ---- fetch what the other FzClient players wear (new players at once, everyone each minute)
                if (!Modules.cosmetics.enabled || !Modules.cosOthers.get()) continue;
                List<UUID> ids = FzUsers.known();
                boolean fresh = false;
                for (UUID id : ids) if (!fetchedFor.contains(id)) fresh = true;
                if (ids.isEmpty() || (!fresh && now - fetchedAt < 60000L)) continue;
                JsonArray arr = new JsonArray();
                for (UUID id : ids) arr.add(new JsonPrimitive(id.toString().replace("-", "")));
                JsonObject body = new JsonObject();
                body.add("uuids", arr);
                JsonObject r = FzUsers.post("/cos/get", body);
                fetchedAt = now;
                fetchedFor = new HashSet<UUID>(ids);
                if (r == null || !r.has("cosmetics")) continue;
                JsonObject all = r.getAsJsonObject("cosmetics");
                Map<UUID, Equip> got = new HashMap<UUID, Equip>();
                for (Map.Entry<String, JsonElement> en : all.entrySet()) {
                    UUID id = uuid(en.getKey());
                    if (id != null && en.getValue().isJsonObject()) got.put(id, Equip.fromJson(en.getValue().getAsJsonObject()));
                }
                for (UUID id : ids) {
                    if (got.containsKey(id)) others.put(id, got.get(id));
                    else others.remove(id);
                }
            } catch (InterruptedException ex) {
                return;
            } catch (Throwable ignored) {
            }
        }
    }

    /** Proves who you are (Mojang session join, like joining a server) and stores what you wear. */
    private static JsonObject publish(net.minecraft.util.Session s, Equip e) throws Exception {
        JsonObject body = new JsonObject();
        body.add("data", e.toJson());
        return proven(s, "/cos/set", body);
    }

    /** POSTs body with name + serverId after a Mojang session join as account s (null for an offline account). */
    private static JsonObject proven(net.minecraft.util.Session s, String path, JsonObject body) throws Exception {
        if (s == null) return null;
        com.mojang.authlib.GameProfile profile = s.getProfile();
        String token = s.getToken();
        if (profile == null || profile.getId() == null || token == null || token.length() < 20) return null;   // offline account
        String serverId = new BigInteger(130, new SecureRandom()).toString(16);
        Minecraft.getMinecraft().getSessionService().joinServer(profile, token, serverId);
        body.addProperty("name", profile.getName());
        body.addProperty("serverId", serverId);
        return FzUsers.post(path, body);
    }

    /** The account of a session (null when it has none). */
    private static UUID idOf(net.minecraft.util.Session s) {
        try {
            return s == null || s.getProfile() == null ? null : s.getProfile().getId();
        } catch (Throwable t) {
            return null;
        }
    }

    /** The session the publish loop last worked for. */
    private static Object loopSession;


    private static String lastNote;

    /** One log line per different result, so the log shows why others might not see your cosmetics. */
    private static void note(String s) {
        if (s.equals(lastNote)) return;
        lastNote = s;
    }

    private static UUID uuid(String hex) {
        if (hex == null || !hex.matches("[0-9a-f]{32}")) return null;
        return UUID.fromString(hex.substring(0, 8) + "-" + hex.substring(8, 12) + "-" + hex.substring(12, 16) + "-"
                + hex.substring(16, 20) + "-" + hex.substring(20));
    }

}
