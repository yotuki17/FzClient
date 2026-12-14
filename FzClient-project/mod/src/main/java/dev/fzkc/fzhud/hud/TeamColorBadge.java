package dev.fzkc.fzhud.hud;

import dev.fzkc.fzhud.feature.BedwarsTeam;
import dev.fzkc.fzhud.render.R;

/**
 * Bed Wars: your team as a small HUD badge (a square in the team colour and its name) for the whole game.
 * A normal HUD element: switched and moved in the HUD editor. On by default (it only shows in a Bed Wars game).
 */
public class TeamColorBadge extends HudElement {
    public static TeamColorBadge instance;

    public TeamColorBadge(float defX, float defY) {
        super("bwteam", "Team Color", "Bed Wars：試合が始まったら自分のチームの色を3秒出す", defX, defY, CENTER, true);
        withBackground();
        instance = this;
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
        if (!preview) alpha *= BedwarsTeam.badgeFade();
        bg(0, 0, lastW, 14f, alpha);
        R.rounded(4f, 3f, 8f, 8f, 2f, R.alpha(t.rgb, alpha));
        R.text(name, 16f, 3f, R.alpha(t.rgb, alpha));
    }
}
