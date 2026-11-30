package dev.fzkc.fzhud.hud;

import dev.fzkc.fzhud.config.BoolSetting;
import dev.fzkc.fzhud.config.ColorSetting;
import dev.fzkc.fzhud.feature.BedwarsInfo;
import dev.fzkc.fzhud.render.R;
import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;

/**
 * Bed Wars: seconds to the next diamond and emerald, their tier, and when the next tier comes. Read from the
 * floating texts above the generators and the sidebar (BedwarsInfo); only shown in a Bed Wars game.
 */
public class GeneratorTimer extends HudElement {
    private static final ItemStack[] ICONS = {new ItemStack(Items.diamond), new ItemStack(Items.emerald)};
    private static final String[] NAMES = {"ダイヤ", "エメラルド"};
    private static final int[] COLORS = {0xFF55FFFF, 0xFF55FF55};
    private static final float ROW = 18f;

    private final BoolSetting showDiamond, showEmerald, icons, tierOn, nextOn, blink;
    private final ColorSetting timeColor;
    private float lastW = 90f, lastH = ROW * 2 + 4;

    public GeneratorTimer(float defX, float defY) {
        super("gentimer", "Generator Timer", "Bed Wars：ダイヤ・エメラルドが次に出るまでの秒数とレベル", defX, defY, LEFT);
        withBackground();
        showDiamond = add(new BoolSetting("diamond", "ダイヤを表示", true));
        showEmerald = add(new BoolSetting("emerald", "エメラルドを表示", true));
        icons = add(new BoolSetting("icons", "アイコンを表示", true));
        tierOn = add(new BoolSetting("tier", "今のレベル I・II・III を表示", true));
        nextOn = add(new BoolSetting("next", "スコアボードから次のレベルまでの時間を表示", true));
        blink = add(new BoolSetting("blink", "出る3秒前から光らせる", true));
        timeColor = add(new ColorSetting("color", "秒数の色", 0xFFFFFFFF));
        BedwarsInfo.genHud = this;   // BedwarsInfo only reads the game while one of its HUDs is on
    }

    @Override public float width() { return lastW; }
    @Override public float height() { return lastH; }

    /** Only in a Bed Wars game, and once something is known. */
    @Override
    public boolean active() {
        if (!BedwarsInfo.inGame()) return false;
        return showDiamond.get() && BedwarsInfo.GENS[0].known() || showEmerald.get() && BedwarsInfo.GENS[1].known();
    }

    private static String clock(int secs) {
        return secs / 60 + ":" + (secs % 60 < 10 ? "0" : "") + secs % 60;
    }

    private final String[] names = new String[2], times = new String[2], nexts = new String[2];
    private final int[] lefts = new int[2];
    private final float[] rowY = new float[2];

    @Override
    public void draw(float alpha, boolean preview) {
        boolean live = !preview || BedwarsInfo.inGame() && (BedwarsInfo.GENS[0].known() || BedwarsInfo.GENS[1].known());
        boolean[] on = {showDiamond.get(), showEmerald.get()};
        if (!on[0] && !on[1]) on[0] = on[1] = preview;   // the editor still shows where it is
        boolean ic = icons.get();
        float nameW = 0, timeW = 0, nextW = 0;
        int rows = 0;
        for (int k = 0; k < 2; k++) {
            if (!on[k]) continue;
            int tier, left, nextTier, nextSecs;
            if (live) {
                BedwarsInfo.Gen g = BedwarsInfo.GENS[k];
                tier = g.tier;
                left = g.secondsLeft();
                nextTier = g.nextTier;
                nextSecs = g.nextTierSeconds();
            } else {
                // the editor's picture
                tier = k == 0 ? 2 : 1;
                left = k == 0 ? 17 : 42;
                nextTier = tier + 1;
                nextSecs = k == 0 ? 299 : 467;
            }
            lefts[k] = left;
            names[k] = Lang.t(NAMES[k]) + (tierOn.get() && tier > 0 ? " " + BedwarsInfo.roman(tier) : "");
            times[k] = left < 0 ? "--" : left + "s";
            nexts[k] = nextOn.get() && nextTier > 0 && nextSecs >= 0 ? BedwarsInfo.roman(nextTier) + " " + clock(nextSecs) : null;
            nameW = Math.max(nameW, R.width(names[k]));
            timeW = Math.max(timeW, R.width(times[k]));
            if (nexts[k] != null) nextW = Math.max(nextW, R.width(nexts[k]));
            rows++;
        }
        if (rows == 0) return;
        float x0 = 5 + (ic ? 18 : 0);
        float timeX = x0 + nameW + 8;
        float nextX = timeX + timeW + 8;
        lastW = (nextW > 0 ? nextX + nextW : timeX + timeW) + 6;
        lastH = rows * ROW + 4;
        bg(0, 0, lastW, lastH, alpha);

        float y = 2;
        long now = System.currentTimeMillis();
        for (int k = 0; k < 2; k++) {
            if (!on[k]) continue;
            rowY[k] = y;
            float ty = y + 5;
            R.text(names[k], x0, ty, R.alpha(COLORS[k], alpha));
            int tc = timeColor.get();
            if (blink.get() && lefts[k] >= 0 && lefts[k] <= 3) {
                float p = 0.5f + 0.5f * (float) Math.sin(now / 90.0);
                tc = R.lerpColor(tc, COLORS[k], p);
            }
            R.text(times[k], timeX + timeW - R.width(times[k]), ty, R.alpha(tc, alpha));
            if (nexts[k] != null) R.text(nexts[k], nextX, ty, R.alpha(R.MUTED, alpha));
            y += ROW;
        }
        if (ic) {
            Minecraft mc = Minecraft.getMinecraft();
            RenderHelper.enableGUIStandardItemLighting();
            for (int k = 0; k < 2; k++) {
                if (!on[k]) continue;
                GlStateManager.pushMatrix();
                GlStateManager.translate(4, rowY[k] + 1, 0);
                mc.getRenderItem().renderItemAndEffectIntoGUI(ICONS[k], 0, 0);
                GlStateManager.popMatrix();
            }
            RenderHelper.disableStandardItemLighting();
        }
        GlStateManager.enableBlend();
    }
}
