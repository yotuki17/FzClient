package dev.fzkc.fzhud.feature;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.util.OptiFineInfo;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.shader.Framebuffer;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GLContext;

import java.nio.ByteBuffer;

/**
 * Color Grading: brightness, contrast, colours of the picture, the light part of what a shader pack was used for.
 * <p>
 * One full-screen pass with our own small GLSL 1.20 program, after the world and the hand are drawn and before the
 * HUD, chat and menus (so those keep their real colours). Hooked in EntityRenderer.updateCameraAndRender at the
 * profiler section "gui" (MixinEntityRenderer); RenderGameOverlayEvent.Pre is a backup in case that point is missed.
 * <ul>
 * <li>The program is built once per session, the texture only again when the window size changes. Nothing happens
 *     on a world or dimension change (that is what made the shader pack freeze on every Hypixel move).</li>
 * <li>Off with OptiFine shaders (the pack does its own colours), when the values are neutral, or after a GL error.</li>
 * <li>Per frame: one copy of the screen into a texture and one quad. No glGetError, no state queries; the GL state is
 *     saved with glPushAttrib so GlStateManager's cached state stays right.</li>
 * </ul>
 */
public final class ColorGrading {
    private ColorGrading() {}

    private static final Logger LOG = LogManager.getLogger("FzClient");

    /** exposure EV, brightness, contrast %, gamma, saturation %, vibrance %, temperature, tint, vignette %, sharpen %. */
    static final float[][] PRESETS = {
            {0f, 0f, 100f, 1.0f, 100f, 0f, 0f, 0f, 0f, 0f},       // 標準 (neutral: nothing is drawn)
            {0f, 0f, 112f, 1.0f, 105f, 10f, 0f, 0f, 15f, 35f},    // くっきり
            {0.05f, 0f, 106f, 1.03f, 118f, 22f, 0f, 0f, 8f, 15f}, // 鮮やか
            {0f, 0f, 112f, 1.04f, 92f, 0f, 8f, -3f, 22f, 10f},    // 映画風
            {0f, 4f, 104f, 1.0f, 105f, 5f, 25f, 3f, 10f, 0f},     // 暖かい
            {0f, 0f, 104f, 1.0f, 95f, 0f, -25f, -2f, 10f, 0f},    // 寒い
    };
    static final int CUSTOM = 6;

    private static boolean registered, broken, built, loggedHook;
    private static int program, texture = -1, texW, texH;
    private static int uTex, uTexel, uAspect, uExposure, uBright, uContrast, uSat, uVib, uInvGamma, uVignette, uSharpen, uWb;
    private static final float[] last = new float[16];
    private static long frame, appliedFrame = -1;

    /** Test counters (the looktune check fails when the hook never ran). */
    public static int gameHookCalls, fallbackCalls, drawn, fallbackDrawn;
    /** Which way the pass was applied last ("gui" or "fallback"), for the test log. */
    public static String lastHook = "";

    /** Client tick: registers the backup hook once. */
    public static void tick() {
        if (registered) return;
        registered = true;
        MinecraftForge.EVENT_BUS.register(new Hook());
        if (Boolean.getBoolean("fzclient.gradebroken")) {   // test only: act as if the program failed to build
            broken = true;
            LOG.warn("ColorGrading: off (forced by -Dfzclient.gradebroken)");
        }
    }

    /** Start of every frame (FzHud's render tick). */
    public static void frameStart() {
        frame++;
    }

    public static final class Hook {
        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public void onOverlay(RenderGameOverlayEvent.Pre event) {
            if (event.type != RenderGameOverlayEvent.ElementType.ALL) return;
            if (appliedFrame == frame) return;   // the main hook already did this frame
            fallbackCalls++;
            apply("fallback");
        }
    }

    /** Main hook: the world and the hand are finished, the HUD has not been drawn yet. */
    public static void afterWorld() {
        gameHookCalls++;
        apply("gui");
    }

    /** True when the module would draw something now (on, usable, not neutral). */
    public static boolean active() {
        if (!Modules.colorGrade.enabled || broken || OptiFineInfo.isShaders()) return false;
        return !neutral(values());
    }

    public static boolean isBroken() {
        return broken;
    }

    private static final float[] custom = new float[10];

    static float[] values() {
        int p = Modules.gradePreset.get();
        if (p >= 0 && p < PRESETS.length) return PRESETS[p];
        custom[0] = Modules.gradeExposure.get();
        custom[1] = Modules.gradeBright.get();
        custom[2] = Modules.gradeContrast.get();
        custom[3] = Modules.gradeGamma.get();
        custom[4] = Modules.gradeSat.get();
        custom[5] = Modules.gradeVib.get();
        custom[6] = Modules.gradeTemp.get();
        custom[7] = Modules.gradeTint.get();
        custom[8] = Modules.gradeVignette.get();
        custom[9] = Modules.gradeSharpen.get();
        return custom;
    }

    private static boolean neutral(float[] v) {
        return Math.abs(v[0]) < 1e-4f && Math.abs(v[1]) < 1e-4f && Math.abs(v[2] - 100f) < 1e-3f && Math.abs(v[3] - 1f) < 1e-4f
                && Math.abs(v[4] - 100f) < 1e-3f && Math.abs(v[5]) < 1e-3f && Math.abs(v[6]) < 1e-3f && Math.abs(v[7]) < 1e-3f
                && v[8] < 1e-3f && v[9] < 1e-3f;
    }

    private static void apply(String hook) {
        if (!Modules.colorGrade.enabled || broken) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.theWorld == null || OptiFineInfo.isShaders()) return;
        float[] v = values();
        if (neutral(v)) return;
        if (!built && !build()) return;

        Framebuffer fb = mc.getFramebuffer();
        boolean useFb = OpenGlHelper.isFramebufferEnabled() && fb != null;
        int w = useFb ? fb.framebufferWidth : mc.displayWidth;
        int h = useFb ? fb.framebufferHeight : mc.displayHeight;
        if (w <= 0 || h <= 0) return;

        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        if (texture == -1) texture = GL11.glGenTextures();
        if (w != texW || h != texH) {
            allocate(w, h);
            if (broken) return;
        }
        GlStateManager.bindTexture(texture);
        GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, w, h);

        GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glDisable(GL11.GL_BLEND);
        GL11.glDisable(GL11.GL_ALPHA_TEST);
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL11.glDisable(GL11.GL_FOG);
        GL11.glDepthMask(false);
        GL11.glColorMask(true, true, true, false);   // the screen's alpha stays as it is

        GL20.glUseProgram(program);
        upload(v, w, h);
        GL11.glBegin(GL11.GL_QUADS);
        GL11.glTexCoord2f(0f, 0f); GL11.glVertex2f(0f, 0f);
        GL11.glTexCoord2f(1f, 0f); GL11.glVertex2f(1f, 0f);
        GL11.glTexCoord2f(1f, 1f); GL11.glVertex2f(1f, 1f);
        GL11.glTexCoord2f(0f, 1f); GL11.glVertex2f(0f, 1f);
        GL11.glEnd();
        GL20.glUseProgram(0);
        GL11.glPopAttrib();

        appliedFrame = frame;
        drawn++;
        if (!"gui".equals(hook)) fallbackDrawn++;
        if (!hook.equals(lastHook) || !loggedHook) {
            loggedHook = true;
            lastHook = hook;
            LOG.info("ColorGrading hook=" + hook);
        }
    }

    // ------------------------------------------------------------------ GL setup

    private static void allocate(int w, int h) {
        for (int i = 0; i < 16 && GL11.glGetError() != 0; i++) { /* an earlier error from someone else must not be blamed on us */ }
        GlStateManager.bindTexture(texture);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGB8, w, h, 0, GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE, (ByteBuffer) null);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_LINEAR);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        texW = w;
        texH = h;
        int err = GL11.glGetError();   // only here, never per frame
        LOG.info("ColorGrading texture " + w + "x" + h + (err != 0 ? " GL error " + err : ""));
        if (err != 0) {
            broken = true;
            LOG.warn("ColorGrading: off (the screen copy texture could not be made)");
        }
    }

    private static final String VERT = "#version 120\n"
            + "varying vec2 uv;\n"
            + "void main(){ uv = gl_MultiTexCoord0.xy; gl_Position = vec4(gl_Vertex.xy * 2.0 - 1.0, 0.0, 1.0); }\n";

    private static final String FRAG = "#version 120\n"
            + "uniform sampler2D tex; uniform vec2 texel; uniform float aspect;\n"
            + "uniform float exposure, brightness, contrast, saturation, vibrance, invGamma, vignette, sharpen;\n"
            + "uniform vec3 wb;\n"
            + "varying vec2 uv;\n"
            + "const vec3 LUMA = vec3(0.2126, 0.7152, 0.0722);\n"
            + "void main(){\n"
            + "  vec3 c = texture2D(tex, uv).rgb;\n"
            + "  if (sharpen > 0.0) {\n"
            + "    vec3 a = texture2D(tex, uv + vec2(texel.x, 0.0)).rgb;\n"
            + "    vec3 b = texture2D(tex, uv - vec2(texel.x, 0.0)).rgb;\n"
            + "    vec3 d = texture2D(tex, uv + vec2(0.0, texel.y)).rgb;\n"
            + "    vec3 e = texture2D(tex, uv - vec2(0.0, texel.y)).rgb;\n"
            + "    vec3 mn = min(min(a, b), min(d, e)), mx = max(max(a, b), max(d, e));\n"
            + "    c = clamp(c + (c - (a + b + d + e) * 0.25) * sharpen * 2.0, min(mn, c), max(mx, c));\n"
            + "  }\n"
            + "  c *= wb * exposure;\n"
            + "  c = pow(max(c, 0.0), vec3(invGamma));\n"
            // contrast around a pivot below the middle grey, so the dark parts (nights, caves) are not crushed
            + "  c = (c - 0.42) * contrast + 0.42 + brightness;\n"
            + "  float l = dot(c, LUMA);\n"
            + "  float sat = max(c.r, max(c.g, c.b)) - min(c.r, min(c.g, c.b));\n"
            + "  c = mix(vec3(l), c, max(0.0, saturation * (1.0 + vibrance * (1.0 - clamp(sat, 0.0, 1.0)))));\n"
            + "  if (vignette > 0.0) {\n"
            + "    vec2 p = (uv - 0.5) * vec2(aspect, 1.0);\n"
            + "    c *= 1.0 - vignette * smoothstep(0.35, 1.05, length(p) * 1.25);\n"
            + "  }\n"
            // a tiny dither (under one step of 8-bit colour) against banding in smooth gradients like the sky
            + "  float n = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));\n"
            + "  c += (n - 0.5) / 255.0;\n"
            + "  gl_FragColor = vec4(clamp(c, 0.0, 1.0), 1.0);\n"
            + "}\n";

    private static boolean build() {
        built = true;   // one try per session
        try {
            if (!OpenGlHelper.shadersSupported || !GLContext.getCapabilities().OpenGL20) {
                broken = true;
                LOG.warn("ColorGrading: off (this PC has no OpenGL 2.0 shaders)");
                return false;
            }
            int vs = compile(GL20.GL_VERTEX_SHADER, VERT);
            int fs = compile(GL20.GL_FRAGMENT_SHADER, FRAG);
            if (vs == 0 || fs == 0) {
                broken = true;
                return false;
            }
            int p = GL20.glCreateProgram();
            GL20.glAttachShader(p, vs);
            GL20.glAttachShader(p, fs);
            GL20.glLinkProgram(p);
            GL20.glDeleteShader(vs);
            GL20.glDeleteShader(fs);
            if (GL20.glGetProgrami(p, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
                LOG.warn("ColorGrading: off (link failed) " + GL20.glGetProgramInfoLog(p, 4096));
                GL20.glDeleteProgram(p);
                broken = true;
                return false;
            }
            program = p;
            uTex = GL20.glGetUniformLocation(p, "tex");
            uTexel = GL20.glGetUniformLocation(p, "texel");
            uAspect = GL20.glGetUniformLocation(p, "aspect");
            uExposure = GL20.glGetUniformLocation(p, "exposure");
            uBright = GL20.glGetUniformLocation(p, "brightness");
            uContrast = GL20.glGetUniformLocation(p, "contrast");
            uSat = GL20.glGetUniformLocation(p, "saturation");
            uVib = GL20.glGetUniformLocation(p, "vibrance");
            uInvGamma = GL20.glGetUniformLocation(p, "invGamma");
            uVignette = GL20.glGetUniformLocation(p, "vignette");
            uSharpen = GL20.glGetUniformLocation(p, "sharpen");
            uWb = GL20.glGetUniformLocation(p, "wb");
            GL20.glUseProgram(p);
            GL20.glUniform1i(uTex, 0);
            GL20.glUseProgram(0);
            java.util.Arrays.fill(last, Float.NaN);
            LOG.info("ColorGrading program ready");
            return true;
        } catch (Throwable t) {
            broken = true;
            LOG.warn("ColorGrading: off (" + t + ")");
            return false;
        }
    }

    private static int compile(int type, String src) {
        int s = GL20.glCreateShader(type);
        GL20.glShaderSource(s, src);
        GL20.glCompileShader(s);
        if (GL20.glGetShaderi(s, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            LOG.warn("ColorGrading: off (compile failed) " + GL20.glGetShaderInfoLog(s, 4096));
            GL20.glDeleteShader(s);
            return 0;
        }
        return s;
    }

    /** Uploads only the uniforms whose value changed (the program keeps them between frames). */
    private static void upload(float[] v, int w, int h) {
        float t = v[6] / 100f, g = v[7] / 100f;
        float r = 1f + 0.15f * t + 0.04f * g, gr = 1f - 0.08f * g, b = 1f - 0.15f * t + 0.04f * g;
        float norm = 0.2126f * r + 0.7152f * gr + 0.0722f * b;
        set1(0, uExposure, (float) Math.pow(2.0, v[0]));
        set1(1, uBright, v[1] / 200f);
        set1(2, uContrast, v[2] / 100f);
        set1(3, uInvGamma, 1f / Math.max(0.1f, v[3]));
        set1(4, uSat, v[4] / 100f);
        set1(5, uVib, v[5] / 100f);
        set1(6, uVignette, v[8] / 100f);
        set1(7, uSharpen, v[9] / 100f * 0.8f);
        set1(8, uAspect, w / (float) h);
        if (last[9] != r / norm || last[10] != gr / norm || last[11] != b / norm) {
            last[9] = r / norm;
            last[10] = gr / norm;
            last[11] = b / norm;
            GL20.glUniform3f(uWb, last[9], last[10], last[11]);
        }
        if (last[12] != 1f / w || last[13] != 1f / h) {
            last[12] = 1f / w;
            last[13] = 1f / h;
            GL20.glUniform2f(uTexel, last[12], last[13]);
        }
    }

    private static void set1(int slot, int loc, float value) {
        if (last[slot] == value) return;
        last[slot] = value;
        GL20.glUniform1f(loc, value);
    }
}
