package dev.fzkc.fzhud.hud;

import dev.fzkc.fzhud.config.ColorSetting;
import dev.fzkc.fzhud.render.R;
import dev.fzkc.fzhud.util.Fmt;
import dev.fzkc.fzhud.util.Tracker;

/** "[0.4 m/s]" movement speed, right aligned. Was the second line of the Clock until 2.0.9 (see util/Relayout). */
public class Speedometer extends HudElement {
    private final ColorSetting color;

    public Speedometer(float defX, float defY) {
        super("speed", "Speedometer", "移動速度を表示", defX, defY);
        keywords("Speed Meter", "Speed", "Clock / Speed");
        color = add(new ColorSetting("color", "文字の色", 0xFF5CE1E6));
    }

    private long speedKey = Long.MIN_VALUE;
    private String speedText = "";

    private String speed() {
        long key = Math.round(Tracker.speed * 10.0);
        if (key != speedKey) {
            speedKey = key;
            speedText = Fmt.append(new StringBuilder(14).append('['), key / 10.0, 1).append(" m/s]").toString();
        }
        return speedText;
    }

    @Override public float width() { return 100f; }
    @Override public float height() { return 10f; }

    @Override
    public void draw(float alpha, boolean preview) {
        String speed = speed();
        R.text(speed, width() - R.width(speed), 0, R.alpha(color.get(), alpha));
    }
}
