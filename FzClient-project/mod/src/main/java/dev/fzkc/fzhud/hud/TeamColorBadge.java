package dev.fzkc.fzhud.hud;

import dev.fzkc.fzhud.Modules;
import dev.fzkc.fzhud.feature.BedwarsTeam;
import dev.fzkc.fzhud.render.R;

/**
 * Bed Wars: your team as a small badge (a square in the team colour and its name) for the whole game. Its ON/OFF is
 * the same as "ずっと画面のすみに小さく出す" on the Chat → Bed Wars page (kept in step by {@link #sync()}).
 */
public class TeamColorBadge extends HudElement {
    public static TeamColorBadge instance;
    private static boolean synced, lastEnabled, lastSetting;

    public TeamColorBadge(float defX, float defY) {
        super("teamcolor", "Team Color", "Bed Wars：自分のチームの色を試合中ずっと小さく出す", defX, defY, CENTER);
        withBackground();
        instance = this;
    }

    /** The HUD switch and the Bed Wars page switch are one: whichever changed last wins (the saved page one at start). */
    public static void sync() {
        TeamColorBadge b = instance;
        if (b == null) return;
        boolean setting = Modules.bwTeamBadge.value;
        if (!synced) {
            synced = true;
            b.enabled = setting;
        } else if (b.enabled != lastEnabled) {
            Modules.bwTeamBadge.value = b.enabled;
        } else if (setting != lastSetting) {
            b.enabled = setting;
        }
        lastEnabled = b.enabled;
        lastSetting = Modules.bwTeamBadge.value;
    }

    private float lastW = 60f;

    @Override public float width() { return lastW; }
    @Override public float height() { return 14f; }

    @Override
    public boolean active() { return BedwarsTeam.showBadge(); }

    @Override
    public void draw(float alpha, boolean preview) {
        BedwarsTeam.Team t = BedwarsTeam.team();
        if (t == null) t = BedwarsTeam.TEAMS[0];   // the editor's picture
        String name = t.label();
        lastW = 4f + 8f + 4f + R.measure(name) + 5f;
        bg(0, 0, lastW, 14f, alpha);
        R.rounded(4f, 3f, 8f, 8f, 2f, R.alpha(t.rgb, alpha));
        R.text(name, 16f, 3f, R.alpha(t.rgb, alpha));
    }
}
