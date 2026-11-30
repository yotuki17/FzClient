package dev.fzkc.fzhud.hud;

import dev.fzkc.fzhud.config.BoolSetting;
import dev.fzkc.fzhud.feature.BedwarsInfo;
import dev.fzkc.fzhud.render.R;
import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * Bed Wars: your team's upgrades and the trap queue, from the purchase lines in the chat (BedwarsInfo). Only shown
 * in a Bed Wars game; starts over with every game.
 */
public class TeamUpgrades extends HudElement {
    /** Icons like the shop's: sword, chestplate, pickaxe, furnace, beacon, dragon egg, boots. */
    private static final ItemStack[] UPGRADE_ICONS = {
            new ItemStack(Items.iron_sword), new ItemStack(Items.iron_chestplate), new ItemStack(Items.golden_pickaxe),
            new ItemStack(Blocks.furnace), new ItemStack(Blocks.beacon), new ItemStack(Blocks.dragon_egg), new ItemStack(Items.iron_boots)};
    /** It's a trap!, Counter-Offensive, Alarm, Miner Fatigue. */
    private static final ItemStack[] TRAP_ICONS = {
            new ItemStack(Blocks.tripwire_hook), new ItemStack(Items.feather), new ItemStack(Blocks.redstone_torch), new ItemStack(Items.iron_pickaxe)};
    private static final float ROW = 12f, ICON_ROW = 17f;

    private final BoolSetting upgradesOn, trapsOn, icons, hideEmpty;
    private float lastW = 100f, lastH = 60f;

    public TeamUpgrades(float defX, float defY) {
        super("teamupgrades", "Team Upgrades", "Bed Wars：チャットから読んだチームのアップグレードと罠の順番", defX, defY, LEFT);
        withBackground();
        upgradesOn = add(new BoolSetting("upgrades", "チームのアップグレードを表示", true));
        trapsOn = add(new BoolSetting("traps", "罠の順番を表示", true));
        icons = add(new BoolSetting("icons", "アイコンを表示", true));
        hideEmpty = add(new BoolSetting("hideempty", "何も買っていない時は隠す", false));
        BedwarsInfo.teamHud = this;   // BedwarsInfo only reads the game while one of its HUDs is on
    }

    @Override public float width() { return lastW; }
    @Override public float height() { return lastH; }

    @Override
    public boolean active() {
        if (!BedwarsInfo.inGame()) return false;
        return !hideEmpty.get() || BedwarsInfo.anyTeamInfo();
    }

    /** One line: a heading, or a name with its icon. */
    private static final class Line {
        String text;
        ItemStack icon;
        int color;
        boolean head;
        float y;
    }

    private final List<Line> pool = new ArrayList<>();
    private final List<Line> lines = new ArrayList<>();

    private Line line(String text, ItemStack icon, int color, boolean head) {
        int i = lines.size();
        while (pool.size() <= i) pool.add(new Line());
        Line l = pool.get(i);
        l.text = text;
        l.icon = icon;
        l.color = color;
        l.head = head;
        lines.add(l);
        return l;
    }

    @Override
    public void draw(float alpha, boolean preview) {
        int[] up = BedwarsInfo.upgrades;
        List<Integer> traps = BedwarsInfo.traps;
        if (preview && !BedwarsInfo.anyTeamInfo()) {
            // the editor's picture
            up = new int[BedwarsInfo.UPGRADES];
            up[BedwarsInfo.SHARP] = 1;
            up[BedwarsInfo.PROT] = 2;
            up[BedwarsInfo.FORGE] = 2;
            traps = new ArrayList<>();
            traps.add(2);
            traps.add(3);
        }
        lines.clear();
        boolean ic = icons.get();
        boolean any = false;
        if (upgradesOn.get()) {
            line(Lang.t("チームのアップグレード"), null, R.ACCENT, true);
            for (int u = 0; u < BedwarsInfo.UPGRADES; u++) {
                if (up[u] <= 0) continue;
                line(BedwarsInfo.upgradeName(u, up[u]), UPGRADE_ICONS[u], up[u] >= BedwarsInfo.MAX[u] ? 0xFF55FF55 : R.TEXT, false);
                any = true;
            }
            if (!any) line(Lang.t("まだなし"), null, R.MUTED, false);
        }
        if (trapsOn.get()) {
            line(Lang.f("罠 {0}/3", traps.size()), null, R.ACCENT, true);
            for (int i = 0; i < traps.size(); i++) {
                int t = traps.get(i);
                line((i + 1) + ". " + BedwarsInfo.TRAPS[t], TRAP_ICONS[t], i == 0 ? 0xFFFFAA55 : R.TEXT, false);
            }
            if (traps.isEmpty()) line(Lang.t("なし・基地が無防備"), null, 0xFFFF7777, false);
        }
        if (lines.isEmpty()) return;

        // lit up for a moment after a change
        float flash = BedwarsInfo.changedAt == 0 ? 0f : Math.max(0f, 1f - (System.currentTimeMillis() - BedwarsInfo.changedAt) / 1500f);
        float w = 40, y = 3;
        for (Line l : lines) {
            boolean withIcon = ic && l.icon != null;
            float rowH = withIcon ? ICON_ROW : ROW;
            l.y = y;
            w = Math.max(w, (withIcon || ic && !l.head ? 18 : 0) + R.width(l.text) + 10);
            y += rowH;
        }
        lastW = w;
        lastH = y + 2;
        bg(0, 0, lastW, lastH, alpha);
        if (flash > 0f) panel(0, 0, lastW, lastH, R.alpha(0x40FFFFFF, flash * alpha), alpha);
        for (Line l : lines) {
            boolean withIcon = ic && l.icon != null;
            float tx = l.head ? 5 : 5 + (ic ? 18 : 0);
            float ty = l.y + (withIcon ? 4.5f : 2f);
            R.text(l.text, tx, ty, R.alpha(l.color, alpha));
        }
        if (ic) {
            Minecraft mc = Minecraft.getMinecraft();
            RenderHelper.enableGUIStandardItemLighting();
            for (Line l : lines) {
                if (l.icon == null) continue;
                GlStateManager.pushMatrix();
                GlStateManager.translate(4, l.y, 0);
                mc.getRenderItem().renderItemAndEffectIntoGUI(l.icon, 0, 0);
                GlStateManager.popMatrix();
            }
            RenderHelper.disableStandardItemLighting();
        }
        GlStateManager.enableBlend();
    }
}
