package dev.fzkc.fzhud.anticheat;

import dev.fzkc.fzhud.hud.HudElement;
import dev.fzkc.fzhud.render.R;

import java.util.List;

/**
 * The /fzac debug lines as a movable HUD element (top middle by default, under the compass, on a dark panel so it
 * stays readable and does not sit on the left-side HUDs). Shown only while /fzac debug is on.
 */
public final class AcDebugHud extends HudElement {
    public static AcDebugHud instance;

    private static final String[] PREVIEW = {"§bチート検知 §7: §a動作中", "§7見ている人: 7", "§fSteve §3EG 1.0/2 §7eg 6/6"};
    private float lastW = 120f, lastH = 34f;

    public AcDebugHud(float defX, float defY) {
        super("acdebug", "Cheat Detection Debug", "/fzac debug の表示 (チート検知が動いているか・判定の進み具合)", defX, defY, CENTER, true);
        withBackground();
        instance = this;
    }

    @Override public float width() { return lastW; }
    @Override public float height() { return lastH; }

    @Override
    public boolean active() {
        return AntiCheat.debug && !AntiCheat.debugLines().isEmpty();
    }

    @Override
    public void draw(float alpha, boolean preview) {
        List<String> lines = AntiCheat.debugLines();
        String[] show = !AntiCheat.debug || lines.isEmpty() ? PREVIEW : lines.toArray(new String[0]);
        float w = 0;
        for (String l : show) w = Math.max(w, R.measure(l));
        lastW = Math.max(60f, w + 8f);
        lastH = show.length * 10f + 4f;
        bg(0, 0, lastW, lastH, alpha);
        float y = 3f;
        for (String l : show) {
            R.text(l, 4f, y, R.alpha(0xFFFFFFFF, alpha));
            y += 10f;
        }
    }
}
