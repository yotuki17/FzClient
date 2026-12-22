package dev.fzkc.fzhud.feature;

import dev.fzkc.fzhud.util.FontCache;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.shader.Framebuffer;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

import java.lang.reflect.Field;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * FzClient's labels over players (nametags, Levelhead line, cheat mark) while an OptiFine shader pack is on.
 * <p>
 * During the entities everything is drawn with the pack's entity program: a box without a texture is coloured by
 * whatever texture was used last (so the background of a nametag is mostly invisible) and the text is lit like a
 * body and changed by the pack's colours. So the labels are only noted there, and drawn once the pack has finished
 * the picture, before the HUD: with the same matrices, the same code and the real colours, as without shaders.
 * <p>
 * What is in front of a label still hides it: the depth of the world is read from OptiFine's depth textures (only
 * looked at) and put into the screen's own depth buffer first. The held item counts as in front of everything.
 */
public final class WorldLabels {
    private WorldLabels() {}

    private static final Logger LOG = LogManager.getLogger("FzClient-WorldLabels");
    private static final boolean OFF = System.getProperty("fzclient.noworldlabels") != null;
    private static final int MAX = 1000;
    /** Just behind the depth given to the held item (0): in front of the whole world, but not of the hand. */
    private static final double IN_FRONT = 1e-5;

    private static final class Label {
        final FloatBuffer view = BufferUtils.createFloatBuffer(16);
        Runnable draw;
    }

    private static final List<Label> labels = new ArrayList<Label>();   // reused
    private static int count;
    private static final FloatBuffer projection = BufferUtils.createFloatBuffer(16);
    private static boolean replaying, hooked, broken, looked, built;
    private static Field shadowPass, depthTextures, depthCount, handDepth;
    private static int program, uHand, uSize;
    /** The fog the entities were drawn in: blindness and lava hide names too. */
    private static boolean fog;
    private static int fogMode;
    private static float fogDensity, fogStart, fogEnd;
    private static final FloatBuffer fogColor = BufferUtils.createFloatBuffer(16);

    /** For checks. */
    public static long drawn;

    /**
     * Called where a label would be drawn, with the camera's matrices set. True = it is drawn later (or not at all,
     * in the pass for the shadows); false = draw it now, the normal way.
     */
    public static boolean later(Runnable draw) {
        if (OFF || replaying || broken || !hooked || !FontCache.shadersWorld() || !ready()) return false;
        try {
            if (shadowPass.getBoolean(null)) return true;   // names cast no shadow
        } catch (IllegalAccessException e) {
            broken = true;
            return false;
        }
        if (count >= MAX) return false;
        if (count == labels.size()) labels.add(new Label());
        if (count == 0) {
            projection.clear();
            GL11.glGetFloat(GL11.GL_PROJECTION_MATRIX, projection);
            fog = GL11.glIsEnabled(GL11.GL_FOG);
            if (fog) {
                fogMode = GL11.glGetInteger(GL11.GL_FOG_MODE);
                fogDensity = GL11.glGetFloat(GL11.GL_FOG_DENSITY);
                fogStart = GL11.glGetFloat(GL11.GL_FOG_START);
                fogEnd = GL11.glGetFloat(GL11.GL_FOG_END);
                fogColor.clear();
                GL11.glGetFloat(GL11.GL_FOG_COLOR, fogColor);
            }
        }
        Label l = labels.get(count);
        l.view.clear();
        GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, l.view);
        l.draw = draw;
        count++;
        return true;
    }

    /** The part of a label that is seen through walls comes next. */
    public static void seeThrough() {
        if (replaying) {
            GlStateManager.enableDepth();
            GL11.glDepthRange(IN_FRONT, IN_FRONT);
        } else {
            GlStateManager.disableDepth();
        }
    }

    /** The part that walls hide comes next. */
    public static void depthTested() {
        if (replaying) GL11.glDepthRange(0.0, 1.0);
        GlStateManager.enableDepth();
    }

    /** Every frame: the world, the hand and the shader pack are finished, the HUD has not been drawn yet. */
    public static void afterWorld() {
        hooked = true;
        if (count == 0) return;
        int n = count;
        count = 0;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.theWorld == null || !worldDepth(mc)) {
            for (int i = 0; i < n; i++) labels.get(i).draw = null;
            return;
        }
        GlStateManager.matrixMode(GL11.GL_PROJECTION);
        GlStateManager.pushMatrix();
        projection.rewind();
        GL11.glLoadMatrix(projection);
        GlStateManager.matrixMode(GL11.GL_MODELVIEW);
        GlStateManager.pushMatrix();
        GlStateManager.setActiveTexture(OpenGlHelper.lightmapTexUnit);
        GlStateManager.disableTexture2D();
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        GlStateManager.enableTexture2D();
        GlStateManager.disableLighting();
        if (fog) {
            GlStateManager.setFog(fogMode);
            GlStateManager.setFogDensity(fogDensity);
            GlStateManager.setFogStart(fogStart);
            GlStateManager.setFogEnd(fogEnd);
            fogColor.clear();
            GL11.glFog(GL11.GL_FOG_COLOR, fogColor);
            GlStateManager.enableFog();
        } else {
            GlStateManager.disableFog();
        }
        GlStateManager.enableAlpha();
        GlStateManager.alphaFunc(GL11.GL_GREATER, 0.1F);
        GlStateManager.depthFunc(GL11.GL_LEQUAL);
        GlStateManager.enableDepth();   // off after a picture effect (looking through a creeper)
        GlStateManager.depthMask(true);
        GlStateManager.enableCull();
        GlStateManager.color(1F, 1F, 1F, 1F);
        replaying = true;
        try {
            for (int i = 0; i < n; i++) {
                Label l = labels.get(i);
                Runnable draw = l.draw;
                l.draw = null;
                l.view.rewind();
                GL11.glLoadMatrix(l.view);
                draw.run();
                drawn++;
            }
        } finally {
            replaying = false;
            GL11.glDepthRange(0.0, 1.0);
            GlStateManager.disableFog();
            GlStateManager.enableDepth();
            GlStateManager.depthMask(true);
            GlStateManager.disableLighting();
            GlStateManager.disableBlend();
            GlStateManager.color(1F, 1F, 1F, 1F);
            GlStateManager.matrixMode(GL11.GL_PROJECTION);
            GlStateManager.popMatrix();
            GlStateManager.matrixMode(GL11.GL_MODELVIEW);
            GlStateManager.popMatrix();
        }
    }

    // ------------------------------------------------------------------ the depth of the world

    private static boolean ready() {
        if (looked) return !broken;
        looked = true;
        try {
            Class<?> c = Class.forName("net.optifine.shaders.Shaders", false, WorldLabels.class.getClassLoader());
            shadowPass = field(c, "isShadowPass");
            depthTextures = field(c, "dfbDepthTextures");
            depthCount = field(c, "usedDepthBuffers");
            handDepth = field(c, "configHandDepthMul");
        } catch (Throwable t) {
            broken = true;
            LOG.warn("labels are drawn inside the shader pack ({})", t.toString());
        }
        return !broken;
    }

    private static Field field(Class<?> c, String name) throws NoSuchFieldException {
        Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    /** Puts the depth of the finished world into the depth buffer of the screen. */
    private static boolean worldDepth(Minecraft mc) {
        if (!built) build();
        if (broken) return false;
        int all, solid;
        float hand;
        try {
            IntBuffer t = (IntBuffer) depthTextures.get(null);
            all = t.get(0);   // everything, with the hand
            solid = depthCount.getInt(null) >= 2 ? t.get(1) : all;   // without water and stained glass: names show behind those
            hand = handDepth.getFloat(null);
        } catch (Throwable t) {
            broken = true;
            LOG.warn("labels are drawn inside the shader pack ({})", t.toString());
            return false;
        }
        if (all <= 0 || solid <= 0) return false;
        Framebuffer fb = mc.getFramebuffer();
        boolean useFb = OpenGlHelper.isFramebufferEnabled() && fb != null;
        if (useFb) fb.bindFramebuffer(false);
        GlStateManager.viewport(0, 0, mc.displayWidth, mc.displayHeight);

        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit + 1);
        int before1 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, solid);
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        int before0 = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, all);

        GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glDepthFunc(GL11.GL_ALWAYS);
        GL11.glDepthMask(true);
        GL11.glColorMask(false, false, false, false);
        GL11.glDisable(GL11.GL_BLEND);
        GL11.glDisable(GL11.GL_ALPHA_TEST);
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL20.glUseProgram(program);
        // the hand is squeezed into the front of the depth range (OptiFine: a factor, 0.125), where nothing of the world is
        GL20.glUniform1f(uHand, hand > 0F && hand < 0.5F ? 0.5F + 0.5F * hand : 0F);
        GL20.glUniform2f(uSize, mc.displayWidth, mc.displayHeight);
        GL11.glBegin(GL11.GL_QUADS);
        GL11.glVertex2f(-1F, -1F);
        GL11.glVertex2f(1F, -1F);
        GL11.glVertex2f(1F, 1F);
        GL11.glVertex2f(-1F, 1F);
        GL11.glEnd();
        GL20.glUseProgram(0);
        GL11.glPopAttrib();

        GL11.glBindTexture(GL11.GL_TEXTURE_2D, before0);
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit + 1);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, before1);
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        return true;
    }

    private static final String VERT = "#version 120\n"
            + "void main(){ gl_Position = vec4(gl_Vertex.xy, 0.0, 1.0); }\n";
    private static final String FRAG = "#version 120\n"
            + "uniform sampler2D all; uniform sampler2D solid; uniform float hand; uniform vec2 size;\n"
            + "void main(){\n"
            + "  vec2 uv = gl_FragCoord.xy / size;\n"
            + "  gl_FragColor = vec4(0.0);\n"
            + "  gl_FragDepth = texture2D(all, uv).r < hand ? 0.0 : texture2D(solid, uv).r;\n"
            + "}\n";

    private static void build() {
        built = true;   // one try per session
        try {
            int p = GL20.glCreateProgram();
            int vs = compile(GL20.GL_VERTEX_SHADER, VERT), fs = compile(GL20.GL_FRAGMENT_SHADER, FRAG);
            GL20.glAttachShader(p, vs);
            GL20.glAttachShader(p, fs);
            GL20.glLinkProgram(p);
            GL20.glDeleteShader(vs);
            GL20.glDeleteShader(fs);
            if (GL20.glGetProgrami(p, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) throw new IllegalStateException(GL20.glGetProgramInfoLog(p, 2048));
            uHand = GL20.glGetUniformLocation(p, "hand");
            uSize = GL20.glGetUniformLocation(p, "size");
            GL20.glUseProgram(p);
            GL20.glUniform1i(GL20.glGetUniformLocation(p, "all"), 0);
            GL20.glUniform1i(GL20.glGetUniformLocation(p, "solid"), 1);
            GL20.glUseProgram(0);
            program = p;
            LOG.info("labels over players are drawn after the shader pack");
        } catch (Throwable t) {
            broken = true;
            LOG.warn("labels are drawn inside the shader pack ({})", t.toString());
        }
    }

    private static int compile(int type, String src) {
        int s = GL20.glCreateShader(type);
        GL20.glShaderSource(s, src);
        GL20.glCompileShader(s);
        if (GL20.glGetShaderi(s, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) throw new IllegalStateException(GL20.glGetShaderInfoLog(s, 2048));
        return s;
    }
}
