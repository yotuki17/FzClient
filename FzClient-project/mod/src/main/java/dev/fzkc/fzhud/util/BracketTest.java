package dev.fzkc.fzhud.util;

import dev.fzkc.fzhud.FzHud;
import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.billiards.client.BilliardSession;
import dev.fzkc.fzhud.billiards.gui.BilliardMenuScreen;
import dev.fzkc.fzhud.billiards.gui.BilliardPauseScreen;
import dev.fzkc.fzhud.config.ChoiceSetting;
import dev.fzkc.fzhud.config.Module;
import dev.fzkc.fzhud.config.PageSetting;
import dev.fzkc.fzhud.config.PixelGridSetting;
import dev.fzkc.fzhud.config.Setting;
import dev.fzkc.fzhud.feature.ServerListTweaks;
import dev.fzkc.fzhud.gui.AccountScreen;
import dev.fzkc.fzhud.gui.CrosshairEditor;
import dev.fzkc.fzhud.gui.KeyBindScreen;
import dev.fzkc.fzhud.gui.ModsScreen;
import dev.fzkc.fzhud.gui.PresetScreen;
import dev.fzkc.fzhud.gui.SettingsScreen;
import dev.fzkc.fzhud.gui.StatsScreen;
import dev.fzkc.fzhud.hud.Crosshair;
import dev.fzkc.fzhud.hud.HudElement;
import dev.fzkc.fzhud.stats.Game;
import dev.fzkc.fzhud.stats.History;
import dev.fzkc.fzhud.stats.PlayerData;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiChat;
import net.minecraft.client.gui.GuiMultiplayer;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiUtilRenderComponents;
import net.minecraft.client.gui.ServerSelectionList;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.entity.item.EntityArmorStand;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.IChatComponent;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.apache.commons.io.IOUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Dev check (-Dfzclient.uitest=brackets): the 50 letters that begin in the right half of their picture, above all the
 * full-width brackets （ ［ ｛ ｜. The game lost its place on the line at such a letter, so nothing after it was seen (see
 * MixinFontRenderer). First the sizes, the widths and the pixels. Then every settings page and the other screens in
 * Japanese: LOOK lines name a text that runs out of the clipped area or the window, or into another text (they are no
 * fails). It cannot tell whether a text runs out of its button or box: look at all pictures br_*.png.
 */
public final class BracketTest {
    private BracketTest() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-DevTest");
    private static final char[] COMMON = {'（', '［', '｛', '｜'};
    private static int passes, fails;

    private static void check(String what, boolean ok) {
        if (ok) passes++;
        else fails++;
        LOG.info("brackets " + (ok ? "PASS " : "FAIL ") + what);
    }

    // ------------------------------------------------------------------ sizes and widths

    /** The game's own file, and the letters in it whose size has the sign. */
    private static byte[] file;
    private static final List<Character> RIGHT = new ArrayList<Character>();

    private static byte[] sizes(FontRenderer font) throws Exception {
        for (Field f : FontRenderer.class.getDeclaredFields()) {
            if (f.getType() != byte[].class) continue;
            f.setAccessible(true);
            return (byte[]) f.get(font);
        }
        throw new NoSuchFieldException("letter sizes");
    }

    private static void readFile(Minecraft mc) throws Exception {
        InputStream in = mc.getResourceManager().getResource(new ResourceLocation("font/glyph_sizes.bin")).getInputStream();
        try {
            file = IOUtils.toByteArray(in);
        } finally {
            in.close();
        }
        for (int c = 0; c < file.length; c++) if (file[c] < 0) RIGHT.add((char) c);
        check("the game's file has " + RIGHT.size() + " letters that begin in the right half, the four brackets among them",
                file.length == 65536 && RIGHT.contains('（') && RIGHT.contains('［') && RIGHT.contains('｛') && RIGHT.contains('｜'));
    }

    private static void sizes(String font, byte[] now) {
        int negative = 0, touched = 0, wrong = 0;
        for (int c = 0; c < file.length; c++) {
            if (now[c] < 0) negative++;
            else if (file[c] >= 0 && now[c] != file[c]) touched++;
            else if (file[c] < 0 && now[c] != (0x70 | file[c] & 15)) wrong++;
        }
        check(font + ": no size with a sign (" + negative + "), the other letters as they were (" + touched
                + " changed), these with their own end (" + wrong + " wrong)", negative + touched + wrong == 0);
    }

    private static void widths(String font, FontRenderer f) {
        int odd = 0;
        StringBuilder which = new StringBuilder();
        for (int c = 1; c < 65536; c++) {
            int w = f.getCharWidth((char) c);
            if (c == 167 ? w == -1 : w >= 0 && w <= 10) continue;
            if (++odd <= 5) which.append(" U+").append(Integer.toHexString(c)).append('=').append(w);
        }
        check(font + ": every letter measures 0 to 10 (" + odd + " do not" + which + ")", odd == 0);
    }

    private static void wrapping(FontRenderer f) {
        StringBuilder b = new StringBuilder("お知らせ（");
        for (int i = 0; i < 40; i++) b.append(i % 9 == 8 ? '［' : 'あ');
        String text = b.append("）｛おわり｝").toString();
        StringBuilder all = new StringBuilder();
        int wide = 0;
        List<String> lines = f.listFormattedStringToWidth(text, 100);
        for (String s : lines) {
            all.append(s);
            if (f.getStringWidth(s) > 100) wide++;
        }
        check("a long text is wrapped (" + lines.size() + " lines, " + wide + " too wide) and nothing is lost",
                lines.size() > 2 && wide == 0 && all.toString().equals(text));
        all.setLength(0);
        wide = 0;
        List<IChatComponent> chat = GuiUtilRenderComponents.splitText(new ChatComponentText(text), 200, f, false, false);
        for (IChatComponent c : chat) {
            all.append(c.getUnformattedText());
            if (f.getStringWidth(c.getFormattedText()) > 200) wide++;
        }
        check("the same in chat (" + chat.size() + " lines, " + wide + " too wide)", chat.size() > 1 && wide == 0 && all.toString().equals(text));
        String cut = f.trimStringToWidth(text, 100), end = f.trimStringToWidth(text, 100, true);
        check("cut to a width: " + cut.length() + " letters from the front, " + end.length() + " from the end",
                text.startsWith(cut) && text.endsWith(end) && cut.length() > 8 && end.length() > 8
                        && f.getStringWidth(cut) <= 100 && f.getStringWidth(end) <= 100);
        // (the game took the letter after a bracket for a colour code: "（l" made the rest of the text bold)
        check("a letter after a bracket is no style code", f.getStringWidth("（lab") == f.getStringWidth("（") + f.getStringWidth("lab"));
    }

    // ------------------------------------------------------------------ pixels

    private static Field pen;
    private static boolean draw;
    private static int frames, badPens, badRest, noRest, noBracket, compared;
    private static String firstBad = "";

    private static int[] pixels(Minecraft mc, int x, int y, int w, int h) {
        if (OpenGlHelper.isFramebufferEnabled()) mc.getFramebuffer().bindFramebuffer(false);
        IntBuffer b = BufferUtils.createIntBuffer(w * h);
        GL11.glReadPixels(x, y, w, h, GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV, b);
        int[] px = new int[w * h];
        b.get(px);
        for (int i = 0; i < px.length; i++) px[i] &= 0xFFFFFF;
        return px;
    }

    /** Pixels of a part of the screen given in GUI units. */
    private static int[] part(Minecraft mc, int s, float x, float y, float w, float h) {
        int x0 = Math.round(x * s), y0 = Math.round(y * s), ww = Math.round(w * s), hh = Math.round(h * s);
        return pixels(mc, x0, mc.displayHeight - y0 - hh, ww, hh);
    }

    private static int lit(int[] px) {
        int n = 0;
        for (int p : px) if (p != 0) n++;
        return n;
    }

    public static final class Hud {
        @SubscribeEvent
        public void draw(RenderGameOverlayEvent.Post e) {
            if (e.type != RenderGameOverlayEvent.ElementType.ALL || !draw) return;
            Minecraft mc = Minecraft.getMinecraft();
            FontRenderer f = mc.fontRendererObj;
            boolean unicode = f.getUnicodeFlag();
            try {
                // frame 1 is drawn the game's way, frame 2 recorded, frame 3 replayed (see FontCache); then all in unicode letters
                f.setUnicodeFlag(frames >= 3);
                pens(f);
                rest(mc, f, e.resolution.getScaleFactor());
            } catch (Exception ex) {
                LOG.error("brackets", ex);
                fails++;
            } finally {
                f.setUnicodeFlag(unicode);
            }
            if (++frames == 6) draw = false;
        }

        private boolean again;

        /** The server list is drawn once more with the mouse on the star of the first server. */
        @SubscribeEvent
        public void star(GuiScreenEvent.DrawScreenEvent.Post e) throws Exception {
            if (again || !(e.gui instanceof GuiMultiplayer)) return;
            again = true;
            try {
                Object list = tweak("selector", GuiMultiplayer.class, e.gui);
                int x = (Integer) tweak("starX", ServerSelectionList.class, list), y = ((ServerSelectionList) list).top + 4 + 12;
                MinecraftForge.EVENT_BUS.post(new GuiScreenEvent.DrawScreenEvent.Post(e.gui, x + 3, y + 3, e.renderPartialTicks));
            } finally {
                again = false;
            }
        }
    }

    private static Object tweak(String method, Class<?> of, Object with) throws Exception {
        Method m = ServerListTweaks.class.getDeclaredMethod(method, of);
        m.setAccessible(true);
        return m.invoke(null, with);
    }

    private static float pen(FontRenderer f, String s, float x, float y, boolean shadow) throws Exception {
        f.drawString(s, x, y, 0xFFFFFF, shadow);
        return pen.getFloat(f) - x;
    }

    /** How far each of the 50 letters moves the pen. */
    private static void pens(FontRenderer f) throws Exception {
        float two = pen(f, "ああ", 0, 0, false);
        for (char c : RIGHT) {
            // (the last column + 1 - 7) half pixels and one between the letters; OptiFine keeps the half
            float want = ((file[c] & 15) + 1 - 7) / 2f + 1, got = pen(f, "あ" + c + "あ", 0, 0, false) - two;
            if (got == want || got == (int) want || "\u2590".indexOf(c) >= 0 && got > 0 && got < 10) continue;   // (that one is a letter of the normal font)
            badPens++;
            if (firstBad.isEmpty()) firstBad = " U+" + Integer.toHexString(c) + " moves " + got + " instead of " + want;
        }
    }

    /** The text after a bracket has the pixels it has when it is drawn alone at that place. */
    private static void rest(Minecraft mc, FontRenderer f, int s) throws Exception {
        String[] styles = {"", "\u00a7l", "\u00a7n", "\u00a7e"};
        for (int shadow = 0; shadow < 2; shadow++) {
            for (String style : styles) {
                for (char c : COMMON) {
                    Gui.drawRect(0, 100, 130, 136, 0xFF000000);
                    float a = pen(f, style + "あ", 5, 126, shadow == 1);
                    float at = 5 + pen(f, style + "あ" + c, 5, 126, shadow == 1);
                    f.drawString(style + "あ" + c + "いう漢A1", 5f, 102f, 0xFFFFFF, shadow == 1);
                    compared++;
                    if (!(at > 5 && at < 60)) {
                        badRest++;
                        noRest++;
                        continue;
                    }
                    f.drawString(style + "いう漢A1", at, 114f, 0xFFFFFF, shadow == 1);
                    int from = (int) Math.ceil(at) + 1;
                    int[] with = part(mc, s, from, 101, 128 - from, 11), alone = part(mc, s, from, 113, 128 - from, 11);
                    if (!Arrays.equals(with, alone)) badRest++;
                    if (lit(with) < 60 * s) noRest++;
                    if (lit(part(mc, s, 5 + a, 101, at - 5 - a, 11)) < 4 * s) noBracket++;
                }
            }
        }
    }

    // ------------------------------------------------------------------ the screens

    /** A text of the frame: its rectangle and the part of the screen it may be seen in, in pixels from the top left. */
    private static final class Seen {
        String text;
        float x0, y0, x1, y1;
        float cx0, cy0, cx1, cy1;
        int alpha;
        boolean marked;
    }

    private static final List<Seen> SEEN = new ArrayList<Seen>();
    private static boolean collect;

    /** The game's font, but it notes where each text went. */
    private static final class Spy extends FontRenderer {
        private final FloatBuffer model = BufferUtils.createFloatBuffer(16), proj = BufferUtils.createFloatBuffer(16);
        private final IntBuffer box = BufferUtils.createIntBuffer(16);

        Spy(Minecraft mc) {
            super(mc.gameSettings, new ResourceLocation("textures/font/ascii.png"), mc.renderEngine, false);
            onResourceManagerReload(mc.getResourceManager());
            setUnicodeFlag(mc.fontRendererObj.getUnicodeFlag());
            setBidiFlag(mc.fontRendererObj.getBidiFlag());
        }

        @Override
        public int drawString(String text, float x, float y, int color, boolean dropShadow) {
            int end = super.drawString(text, x, y, color, dropShadow);
            if (collect && text != null && !text.trim().isEmpty()) note(text, x, y, end - (dropShadow ? 1 : 0), color);
            return end;
        }

        private void note(String text, float x, float y, float end, int color) {
            GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, model);
            GL11.glGetFloat(GL11.GL_PROJECTION_MATRIX, proj);
            if (proj.get(15) != 1f) return;   // in the world
            Minecraft mc = Minecraft.getMinecraft();
            Seen s = new Seen();
            s.text = text;
            s.alpha = (color & 0xFC000000) == 0 ? 255 : color >>> 24;
            s.x0 = px(x, y, mc.displayWidth);
            s.x1 = px(end, y, mc.displayWidth);
            s.y0 = py(x, y, mc.displayHeight);
            s.y1 = py(x, y + 8, mc.displayHeight);
            s.cx1 = mc.displayWidth;
            s.cy1 = mc.displayHeight;
            if (GL11.glIsEnabled(GL11.GL_SCISSOR_TEST)) {
                GL11.glGetInteger(GL11.GL_SCISSOR_BOX, box);
                s.cx0 = box.get(0);
                s.cx1 = s.cx0 + box.get(2);
                s.cy1 = mc.displayHeight - box.get(1);
                s.cy0 = s.cy1 - box.get(3);
            }
            for (int i = 0; i < text.length(); i++) if (RIGHT.contains(text.charAt(i))) s.marked = true;
            SEEN.add(s);
        }

        private float px(float x, float y, int w) {
            float ex = model.get(0) * x + model.get(4) * y + model.get(12);
            return ((proj.get(0) * ex + proj.get(12)) * 0.5f + 0.5f) * w;
        }

        private float py(float x, float y, int h) {
            float ey = model.get(1) * x + model.get(5) * y + model.get(13);
            return (0.5f - (proj.get(5) * ey + proj.get(13)) * 0.5f) * h;
        }
    }

    private interface Open { void run(Minecraft mc) throws Exception; }

    /** One look at a screen. */
    private static final class View {
        final String name;
        final Open open;
        /** Settings pages: the next view is further down, unless nothing new came. */
        final boolean scrolled;

        View(String name, boolean scrolled, Open open) {
            this.name = name;
            this.scrolled = scrolled;
            this.open = open;
        }
    }

    private static final List<View> VIEWS = new ArrayList<View>();
    private static final Map<String, String> TEXTS = new LinkedHashMap<String, String>();
    private static final List<BufferedImage> CROPS = new ArrayList<BufferedImage>();
    private static final List<Boolean> CROP_ODD = new ArrayList<Boolean>();
    private static String lastPage = "", lastTexts = "", skipPage = "";
    private static int odd, looked;

    private static void view(String name, Open o) { VIEWS.add(new View(name, false, o)); }

    private static void set(Object on, String field, Object value) throws Exception {
        Field f = on.getClass().getDeclaredField(field);
        f.setAccessible(true);
        f.set(on, value);
    }

    private static void views(final Minecraft mc) {
        List<Module> all = new ArrayList<Module>(Modules.FEATURES);
        for (HudElement e : FzHud.elements) if (!all.contains(e)) all.add(e);
        all.add(Modules.clientPage());
        for (final Module m : all) {
            int pages = 0;
            for (Setting s : m.settings) if (s instanceof PageSetting) pages++;
            for (int p = 0; p < Math.max(1, pages); p++) {
                final int page = p;
                for (int y = 0; y <= 2400; y += 200) {
                    final int to = y;
                    VIEWS.add(new View(m.id + " page " + p, true, new Open() {
                        public void run(Minecraft mc) {
                            SettingsScreen s = new SettingsScreen(m, null);
                            s.devPage(page);
                            s.devScroll(to);
                            mc.displayGuiScreen(s);
                        }
                    }));
                }
            }
            int page = -1;
            for (Setting s : m.settings) {
                if (s instanceof PageSetting) page++;
                if (!(s instanceof ChoiceSetting)) continue;
                boolean any = false;
                for (String o : ((ChoiceSetting) s).options) for (char c : COMMON) if (o.indexOf(c) >= 0) any = true;
                if (!any) continue;
                final ChoiceSetting choice = (ChoiceSetting) s;
                final int on = Math.max(0, page);
                view(m.id + " choices of " + s.key, new Open() {
                    public void run(Minecraft mc) {
                        SettingsScreen g = new SettingsScreen(m, null);
                        g.devPage(on);
                        mc.displayGuiScreen(g);
                        g.devPopup(choice.key);
                    }
                });
                // each such option as the chosen one, in its row
                for (int i = 0; i < choice.options.length; i++) {
                    if (choice.options[i].indexOf('（') < 0) continue;
                    final int option = i, was = choice.index;
                    view(m.id + " " + s.key + " = " + i, new Open() {
                        public void run(Minecraft mc) {
                            choice.index = option;
                            mc.displayGuiScreen(new SettingsScreen(m, null).focus(choice));
                        }
                    });
                    view(null, new Open() { public void run(Minecraft mc) { choice.index = was; } });
                }
            }
        }
        for (int c = 0; c <= Module.Category.values().length; c++) {
            final int cat = c;
            view("mods category " + c, new Open() {
                public void run(Minecraft mc) {
                    ModsScreen.devShow(cat);
                    mc.displayGuiScreen(new ModsScreen(null));
                }
            });
        }
        view("accounts", new Open() { public void run(Minecraft mc) { mc.displayGuiScreen(new AccountScreen(null)); } });
        view("key binds", new Open() { public void run(Minecraft mc) { mc.displayGuiScreen(new KeyBindScreen(null)); } });
        view("key binds, waiting for a key", new Open() {
            public void run(Minecraft mc) throws Exception { set(mc.currentScreen, "editing", mc.gameSettings.keyBindJump); }
        });
        String[] said = {"今の設定は上書きされます（自動でバックアップを取ります）。もう一度押すと読み込みます",
                "クリップボードに FzClient のコード（6文字か、FZ で始まる文字）がありません",
                "コピーしました: ABC123（Discord などに貼れば共有できます）", "サーバーにつながらないので長いコードをコピーしました（1234 文字）"};
        for (final String text : said) {
            view("presets", new Open() {
                public void run(Minecraft mc) throws Exception {
                    PresetScreen s = new PresetScreen(null);
                    mc.displayGuiScreen(s);
                    Method say = PresetScreen.class.getDeclaredMethod("say", String.class, boolean.class);
                    say.setAccessible(true);
                    say.invoke(s, text, false);
                }
            });
        }
        for (final HudElement e : FzHud.elements) {
            if (!(e instanceof Crosshair)) continue;
            for (Setting s : e.settings) {
                if (!(s instanceof PixelGridSetting)) continue;
                final PixelGridSetting grid = (PixelGridSetting) s;
                view("crosshair editor", new Open() {
                    public void run(Minecraft mc) { mc.displayGuiScreen(new CrosshairEditor(grid, (Crosshair) e, null)); }
                });
            }
        }
        view("server list", new Open() {
            public void run(Minecraft mc) throws Exception {
                GuiMultiplayer g = new GuiMultiplayer(null);
                mc.displayGuiScreen(g);
                // one server that is not there, on this PC, instead of the saved ones (they are asked when they are drawn first)
                ServerList list = g.getServerList();
                while (list.countServers() > 0) list.removeServerData(0);
                list.addServerData(new ServerData("Test", "127.0.0.1:1", false));
                ((ServerSelectionList) tweak("selector", GuiMultiplayer.class, g)).func_148195_a(list);
            }
        });
        final boolean billiards = Modules.billiards.enabled;
        view("billiards off", new Open() {
            public void run(Minecraft mc) {
                Modules.billiards.enabled = false;
                mc.displayGuiScreen(new BilliardMenuScreen(null));
            }
        });
        view("billiards", new Open() {
            public void run(Minecraft mc) {
                Modules.billiards.enabled = true;
                mc.displayGuiScreen(new BilliardMenuScreen(null));
            }
        });
        view("billiards paused", new Open() {
            public void run(Minecraft mc) {
                BilliardSession.startCpu(false);
                mc.displayGuiScreen(new BilliardPauseScreen(null));
            }
        });
        view(null, new Open() {
            public void run(Minecraft mc) {
                BilliardSession.quit();
                Modules.billiards.enabled = billiards;
            }
        });
        // /pv: the estimated winstreak, the refresh button's tooltip, a nick
        view("pv", new Open() {
            public void run(Minecraft mc) throws Exception {
                Map<String, Long> c = new HashMap<String, Long>();
                Object[] v = {"bw.star", 462, "bw.w", 1000, "bw.l", 1923, "bw.fk", 6390, "bw.fd", 3000, "bw.k", 5300, "bw.d", 10000,
                        "bw.bb", 1420, "bw.bl", 1000, "bw.wse", 12};
                for (int i = 0; i < v.length; i += 2) c.put((String) v[i], ((Number) v[i + 1]).longValue());
                StatsScreen s = new StatsScreen("Test", Game.BEDWARS, null, History.Period.TOTAL);
                mc.displayGuiScreen(s);
                s.devShow(PlayerData.dev(new UUID(1, 1), "Test", false, c), Game.BEDWARS, null, History.Period.TOTAL, false);
            }
        });
        view("pv, mouse on the refresh button", new Open() {
            public void run(Minecraft mc) throws Exception {
                Method m = StatsScreen.class.getDeclaredMethod("refreshRect");
                m.setAccessible(true);
                float[] r = (float[]) m.invoke(mc.currentScreen);
                set(mc.currentScreen, "devMouse", new float[]{r[0] + r[2] / 2, r[1] + r[3] / 2});
            }
        });
        view("pv of a nick", new Open() {
            public void run(Minecraft mc) throws Exception {
                StatsScreen s = new StatsScreen("Test", Game.BEDWARS, null, History.Period.TOTAL);
                mc.displayGuiScreen(s);
                s.devShow(PlayerData.dev(new UUID(1, 2), "Test", true, new HashMap<String, Long>()), Game.BEDWARS, null, History.Period.TOTAL, false);
            }
        });
    }

    private static String plain(String s) { return s.replaceAll("\u00a7.", "").trim(); }

    /** Looks at the texts of the frame that was just drawn. */
    private static void judge(Minecraft mc, View v) {
        int s = new net.minecraft.client.gui.ScaledResolution(mc).getScaleFactor();
        for (Seen t : SEEN) {
            if (!t.marked || t.alpha < 20 || t.y1 <= t.cy0 || t.y0 >= t.cy1) continue;   // (scrolled out of sight)
            looked++;
            StringBuilder why = new StringBuilder();
            if (t.x1 > t.cx1 + 1 || t.x0 < t.cx0 - 1) why.append(" runs out of its place by ").append(Math.round(Math.max(t.x1 - t.cx1, t.cx0 - t.x0)));
            for (Seen u : SEEN) {
                if (u == t || u.alpha < 20 || plain(u.text).equals(plain(t.text))) continue;
                float w = Math.min(Math.min(t.x1, u.x1), Math.min(t.cx1, u.cx1)) - Math.max(Math.max(t.x0, u.x0), Math.max(t.cx0, u.cx0));
                float h = Math.min(Math.min(t.y1, u.y1), Math.min(t.cy1, u.cy1)) - Math.max(Math.max(t.y0, u.y0), Math.max(t.cy0, u.cy0));
                if (w > 1.5f * s && h > 3 * s) why.append(" runs into '").append(plain(u.text)).append("'");
            }
            String key = plain(t.text) + why;
            if (TEXTS.containsKey(key)) continue;
            TEXTS.put(key, v.name);
            if (why.length() > 0) odd++;
            LOG.info("brackets " + (why.length() > 0 ? "LOOK" : "text") + " #" + CROPS.size() + " [" + v.name + "] " + plain(t.text) + " |" + why);
            int x = Math.max(0, (int) t.x0 - 40 * s / 2), y = Math.max(0, (int) t.y0 - 7 * s);
            int w = Math.min(mc.displayWidth - x, Math.min(780, (int) (t.x1 - t.x0) + 40 * s)), h = Math.min(mc.displayHeight - y, 22 * s);
            BufferedImage img = new BufferedImage(Math.max(1, w), Math.max(1, h), BufferedImage.TYPE_INT_RGB);
            if (w > 0 && h > 0) {
                int[] px = pixels(mc, x, mc.displayHeight - y - h, w, h);
                for (int j = 0; j < h; j++) img.setRGB(0, h - 1 - j, w, 1, px, j * w, w);
            }
            CROPS.add(img);
            CROP_ODD.add(why.length() > 0);
        }
    }

    /** All cut out texts on sheets, two beside each other, with their numbers; red = LOOK. */
    private static void sheets(Minecraft mc) throws Exception {
        int cell = 0;
        for (BufferedImage b : CROPS) cell = Math.max(cell, b.getHeight() + 6);
        int rows = Math.max(1, 1400 / Math.max(1, cell)), each = rows * 2;
        for (int n = 0; n * each < CROPS.size(); n++) {
            BufferedImage sheet = new BufferedImage(1660, rows * cell, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = sheet.createGraphics();
            for (int i = n * each; i < Math.min(CROPS.size(), (n + 1) * each); i++) {
                int k = i - n * each, x = k / rows * 830, y = k % rows * cell;
                g.setColor(CROP_ODD.get(i) ? Color.RED : Color.WHITE);
                g.drawString("#" + i, x + 4, y + 20);
                g.drawImage(CROPS.get(i), x + 44, y + 3, null);
                g.drawRect(x + 43, y + 2, CROPS.get(i).getWidth() + 1, CROPS.get(i).getHeight() + 1);
            }
            g.dispose();
            File dir = new File(mc.mcDataDir, "screenshots");
            dir.mkdirs();
            javax.imageio.ImageIO.write(sheet, "png", new File(dir, "br_sheet_" + n + ".png"));
        }
    }

    // ------------------------------------------------------------------ steps

    private static FontRenderer own;
    private static int at = -1, opened, langBefore;
    private static View now;

    /** After each frame. */
    public static void frame(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !collect) return;
        collect = false;
        try {
            Minecraft mc = Minecraft.getMinecraft();
            judge(mc, now);
            if (!now.scrolled && !now.name.contains(" choices of ") && !now.name.contains(" = "))
                DevTest.shot(mc, "br_view_" + at + "_" + now.name.replaceAll("[^a-z]+", "_"));
            if (now.scrolled) {
                StringBuilder b = new StringBuilder();
                for (Seen t : SEEN) b.append(t.text).append('@').append(Math.round(t.y0)).append('\n');
                if (now.name.equals(lastPage) && b.toString().equals(lastTexts)) skipPage = now.name;   // the end of the page
                lastPage = now.name;
                lastTexts = b.toString();
            }
        } catch (Throwable t) {
            LOG.error("brackets", t);
            check("no error in " + now.name + ": " + t, false);
        }
    }

    public static void tick(Minecraft mc, int w) {
        try {
            step(mc, w);
        } catch (Throwable t) {
            LOG.error("brackets", t);
            check("no error at tick " + w + ": " + t, false);
            if (w > 200) finish(mc);
        }
    }

    private static void step(final Minecraft mc, int w) throws Exception {
        if (w == 40) {
            langBefore = Modules.langChoice.index;
            Modules.langChoice.index = 0;
            Modules.optimize.enabled = true;
            Modules.optFont.value = true;
            pen = ReflectionHelper.findField(FontRenderer.class, "posX", "field_78295_j");
            readFile(mc);
            sizes("the game's font", sizes(mc.fontRendererObj));
            sizes("the enchanting font", sizes(mc.standardGalacticFontRenderer));
            widths("the game's font", mc.fontRendererObj);
            boolean unicode = mc.fontRendererObj.getUnicodeFlag();
            mc.fontRendererObj.setUnicodeFlag(true);
            widths("with unicode letters only", mc.fontRendererObj);
            mc.fontRendererObj.setUnicodeFlag(unicode);
            wrapping(mc.fontRendererObj);
            mc.fontRendererObj.onResourceManagerReload(mc.getResourceManager());
            sizes("after the resource packs were read again", sizes(mc.fontRendererObj));
            MinecraftForge.EVENT_BUS.register(new Hud());
            // a name in the world, and what other players write
            EntityArmorStand stand = new EntityArmorStand(mc.theWorld);
            double yaw = Math.toRadians(mc.thePlayer.rotationYaw);
            stand.setPosition(mc.thePlayer.posX - Math.sin(yaw) * 3, mc.thePlayer.posY, mc.thePlayer.posZ + Math.cos(yaw) * 3);
            stand.setCustomNameTag("前（なか）［かく］｛なみ｝｜うしろ");
            stand.setAlwaysRenderNameTag(true);
            mc.theWorld.addEntityToWorld(-91500, stand);
            mc.thePlayer.rotationPitch = mc.thePlayer.prevRotationPitch = 0f;
            String[] chat = {"<Steve> おはよう（今日は土曜）ですね", "［お知らせ］大会は 20 時から｛場所: ロビー 3｝｜参加は自由",
                    "<Alex> （笑）", "Hypixel にこの名前のデータがありません（ニックネームの可能性が高い）",
                    Lang.t("Discordのデスクトップアプリが見つかりません（開いているか、通常の権限で起動しているか確認してください）")};
            for (String c : chat) mc.ingameGUI.getChatGUI().printChatMessage(new ChatComponentText(c));
        } else if (w == 60) {
            draw = true;
        } else if (w == 80) {
            check("after each of the " + RIGHT.size() + " letters the pen is where it should be (" + badPens + " wrong" + firstBad + ")", frames == 6 && badPens == 0);
            check(compared + " texts after a bracket: the pixels they have alone (" + badRest + " differ), all to be seen (" + noRest + " not)",
                    compared == 6 * 32 && badRest == 0 && noRest == 0);
            check("the brackets themselves are drawn (" + noBracket + " not)", noBracket == 0);
            DevTest.shot(mc, "br_world");
            mc.displayGuiScreen(new GuiChat("なんでやねん（笑）おもろい［ほんま］"));
        } else if (w == 90) {
            DevTest.shot(mc, "br_chat");
            mc.ingameGUI.getChatGUI().clearChatMessages();   // (they would shine through the screens below)
            mc.displayGuiScreen(null);
            own = mc.fontRendererObj;
            mc.fontRendererObj = new Spy(mc);
            sizes("a font made later", sizes(mc.fontRendererObj));
            views(mc);
            LOG.info("brackets views " + VIEWS.size());
        } else if (w > 90 && at < VIEWS.size()) {
            if (at < 0 || w - opened >= 5) {
                do {
                    at++;
                } while (at < VIEWS.size() && VIEWS.get(at).scrolled && VIEWS.get(at).name.equals(skipPage));
                if (at == VIEWS.size()) {
                    sheets(mc);
                    check(looked + " times a text with such a letter on " + VIEWS.size() + " views, " + TEXTS.size() + " different ones; to look at: " + odd, looked > 20);
                    finish(mc);
                    return;
                }
                now = VIEWS.get(at);
                now.open.run(mc);
                opened = now.name == null ? w - 5 : w;
            } else if (w - opened == 4 && now.name != null) {
                SEEN.clear();
                collect = true;
            }
        }
    }

    private static void finish(Minecraft mc) {
        at = VIEWS.size();
        if (own != null) mc.fontRendererObj = own;
        mc.displayGuiScreen((GuiScreen) null);
        Modules.langChoice.index = langBefore;
        LOG.info("brackets done fails=" + fails + " (" + passes + " passed)");
        mc.shutdown();
    }
}
