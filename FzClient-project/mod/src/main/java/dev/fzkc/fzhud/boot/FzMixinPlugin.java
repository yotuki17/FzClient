package dev.fzkc.fzhud.boot;

import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * Applies FzClient's mixins only when the FzClient Launcher started the game (see LaunchGuard). Without it the
 * game stays exactly vanilla as far as FzClient is concerned.
 * <p>
 * preApply / postApply are written twice: Mixin 0.7 (bundled) passes its own relocated ClassNode, Mixin 0.8 (when
 * another mod brings it) the plain ASM one. The JVM calls whichever matches the Mixin that is running.
 */
public class FzMixinPlugin implements IMixinConfigPlugin {

    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;   // the refmap named in mixins.fzhud.json
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        // a dev-check helper: only in the item cache check (-Dfzclient.uitest=itemcache), never in normal play
        if (mixinClassName.endsWith(".MixinTestClock")) return LaunchGuard.ok() && "itemcache".equals(System.getProperty("fzclient.uitest"));
        return LaunchGuard.ok();
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    // Mixin 0.7
    @Override
    public void preApply(String targetClassName, org.spongepowered.asm.lib.tree.ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        lightCode(mixinClassName, targetClass, false);
    }

    @Override
    public void postApply(String targetClassName, org.spongepowered.asm.lib.tree.ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        lightCode(mixinClassName, targetClass, true);
    }

    // Mixin 0.8
    public void preApply(String targetClassName, org.objectweb.asm.tree.ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        lightCode(mixinClassName, targetClass, false);
    }

    public void postApply(String targetClassName, org.objectweb.asm.tree.ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        lightCode(mixinClassName, targetClass, true);
    }

    // ---------------------------------------------------------------- does another mod change the light code?

    /** The methods of the game that util/LightCheck works instead of. */
    private static final String[] WORLD = {"func_180500_c", "func_175638_a", "func_175642_b", "func_175663_a", "func_72903_x",
            "func_175653_a", "func_175678_i"},
            CHUNK = {"func_76594_o", "func_76603_b", "func_76590_a", "func_177413_a", "func_177431_a",
                    "func_177444_d", "func_150808_b", "func_177437_b"};
    /** Their code in the unchanged game, as a number ({@link #look}). */
    private static final int WORLD_CODE = 317514365, CHUNK_CODE = -1006298379;
    /**
     * Set when another mod changes them (Dynamic Lights for held torches, FzClientOpt for the edge of the loaded chunks):
     * LightCheck then leaves everything to that mod's way. A property, because this class and the game's are loaded by
     * different class loaders.
     */
    public static final String OTHER_LIGHT = "fzclient.otherlight";

    /** Before any mixin: changes made to the class file. After all mixins (of all mods): changes made by theirs. */
    private static void lightCode(String mixin, Object target, boolean after) {
        boolean world = mixin.endsWith(".MixinWorldLight");
        if (!world && !mixin.endsWith(".MixinChunkLight")) return;
        String[] methods = world ? WORLD : CHUNK;
        String why;
        try {
            if (after) {
                why = foreign(target, methods);
            } else {
                int now = look(target, methods);
                why = now == (world ? WORLD_CODE : CHUNK_CODE) ? null : "code " + now;
            }
        } catch (Exception e) {
            why = e.toString();
        }
        if (why == null) return;
        String before = System.getProperty(OTHER_LIGHT);
        System.setProperty(OTHER_LIGHT, (before == null ? "" : before + ", ") + (world ? "World: " : "Chunk: ") + why);
    }

    /** What another mod's mixin does in these methods: replaces one, or has something called from it. Null = nothing. */
    private static String foreign(Object classNode, String... names) throws Exception {
        for (String name : names) {
            for (Object m : (List<?>) classNode.getClass().getField("methods").get(classNode)) {
                if (!name.equals(m.getClass().getField("name").get(m))) continue;
                List<?> notes = (List<?>) m.getClass().getField("visibleAnnotations").get(m);
                if (notes != null) for (Object a : notes) {
                    if (String.valueOf(a.getClass().getField("desc").get(a)).endsWith("/MixinMerged;")) return name + " replaced";
                }
                Object code = m.getClass().getField("instructions").get(m);
                for (Object i : (Object[]) code.getClass().getMethod("toArray").invoke(code)) {
                    int op = (Integer) i.getClass().getMethod("getOpcode").invoke(i);
                    if (op < 182 || op > 185) continue;   // only calls
                    String called = (String) i.getClass().getField("name").get(i);
                    if (called.indexOf('$') >= 0 && !called.contains("fzhud$")) return name + " calls " + called;
                }
            }
        }
        return null;
    }

    /** A number made of all instructions of these methods. By reflection, for the ASM of both Mixins. */
    private static int look(Object classNode, String... names) throws Exception {
        java.util.Map<Class<?>, List<java.lang.reflect.Field>> parts = new java.util.HashMap<Class<?>, List<java.lang.reflect.Field>>();
        int h = 0;
        for (String name : names) {
            for (Object m : (List<?>) classNode.getClass().getField("methods").get(classNode)) {
                if (!name.equals(m.getClass().getField("name").get(m))) continue;
                Object code = m.getClass().getField("instructions").get(m);
                for (Object i : (Object[]) code.getClass().getMethod("toArray").invoke(code)) {
                    int op = (Integer) i.getClass().getMethod("getOpcode").invoke(i);
                    if (op < 0) continue;   // labels and line numbers
                    h = h * 31 + op;
                    List<java.lang.reflect.Field> fields = parts.get(i.getClass());
                    if (fields == null) {
                        parts.put(i.getClass(), fields = new java.util.ArrayList<java.lang.reflect.Field>());
                        for (String f : new String[] {"operand", "cst", "owner", "name"}) {
                            try {
                                fields.add(i.getClass().getField(f));
                            } catch (NoSuchFieldException other) {
                                // another kind of instruction
                            }
                        }
                    }
                    for (java.lang.reflect.Field f : fields) h = h * 31 + String.valueOf(f.get(i)).hashCode();
                }
            }
        }
        return h;
    }
}
