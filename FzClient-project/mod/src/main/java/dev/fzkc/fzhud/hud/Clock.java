package dev.fzkc.fzhud.hud;

import dev.fzkc.fzhud.config.BoolSetting;
import dev.fzkc.fzhud.config.ColorSetting;
import dev.fzkc.fzhud.render.R;

import java.text.SimpleDateFormat;
import java.util.Date;

/**
 * "[03 : 28 : 00]" clock, right aligned. Until 2.0.9 this element ("clock") also showed the speed; that is the
 * Speedometer now (util/Relayout gives it the old switches, colour, size and place).
 */
public class Clock extends HudElement {
    private final SimpleDateFormat fmt24 = new SimpleDateFormat("HH' : 'mm' : 'ss");
    private final SimpleDateFormat fmt12 = new SimpleDateFormat("hh' : 'mm' : 'ss a", java.util.Locale.JAPANESE);
    private final SimpleDateFormat fmt12en = new SimpleDateFormat("hh' : 'mm' : 'ss a", java.util.Locale.ENGLISH);
    private final BoolSetting h24;
    private final ColorSetting color;

    public Clock(float defX, float defY) {
        super("clock", "Clock", "今の時刻を表示", defX, defY);
        keywords("Clock / Speed", "Time");
        h24 = add(new BoolSetting("24h", "24時間表記", true));
        color = add(new ColorSetting("color", "文字の色", 0xFF5CE1E6));
    }

    private long clockSec = -1;
    private boolean clock24, clockEn;
    private String clockText = "";

    private String clock() {
        long sec = System.currentTimeMillis() / 1000L;
        boolean is24 = h24.get();
        boolean en = dev.fzkc.fzhud.util.Lang.english();
        if (sec != clockSec || is24 != clock24 || en != clockEn) {
            clockEn = en;
            clockSec = sec;
            clock24 = is24;
            clockText = "[" + (is24 ? fmt24 : en ? fmt12en : fmt12).format(new Date(sec * 1000L)) + "]";
        }
        return clockText;
    }

    @Override public float width() { return 100f; }
    @Override public float height() { return 10f; }

    @Override
    public void draw(float alpha, boolean preview) {
        String clock = clock();
        R.text(clock, width() - R.width(clock), 0, R.alpha(color.get(), alpha));
    }
}
