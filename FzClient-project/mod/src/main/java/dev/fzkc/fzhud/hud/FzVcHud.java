package dev.fzkc.fzhud.hud;

import dev.fzkc.fzhud.config.BoolSetting;
import dev.fzkc.fzhud.config.SliderSetting;
import dev.fzkc.fzhud.feature.Vc;
import dev.fzkc.fzhud.render.R;

import java.util.ArrayList;
import java.util.List;

/**
 * FzClient VC on screen: the people in my room, each with a dot that turns green while they talk (the others stay
 * dim), and the room's title under them. Only there while I am in a room; the voice and the room live in the
 * launcher ({@link Vc} holds what it last said).
 */
public class FzVcHud extends HudElement {
    private final BoolSetting talkingOnly, showSelf, showHeader;
    private final SliderSetting pillAlpha;

    private float lastW = 80, lastH = 30;

    public FzVcHud(float defX, float defY) {
        super("fzvc", "FzClient VC", "FzClient のボイスチャットで、同じ部屋の人と話している人を表示", defX, defY, LEFT, true);
        talkingOnly = add(new BoolSetting("talkonly", "話している人だけ表示", false));
        showSelf = add(new BoolSetting("self", "自分も表示", true));
        showHeader = add(new BoolSetting("header", "部屋の名前を表示", true));
        pillAlpha = add(new SliderSetting("pillalpha", "背景の濃さ", 0, 1, 0.05, 0.75, ""));
    }

    private static final class Row {
        final String name;
        final boolean talking, muted;
        Row(String name, boolean talking, boolean muted) { this.name = name; this.talking = talking; this.muted = muted; }
    }

    private List<Row> rows(boolean preview) {
        List<Row> out = new ArrayList<Row>();
        Vc.State s = Vc.state();
        if (!Vc.inRoom() || s == null || s.room == null) {
            if (preview) {
                // a sample for the HUD editor
                out.add(new Row("Alice", true, false));
                out.add(new Row("Bob", false, false));
                out.add(new Row("Charlie", false, true));
            }
            return out;
        }
        String me = s.me != null ? s.me.uuid : "";
        boolean only = talkingOnly.get(), self = showSelf.get();
        for (Vc.Person p : s.room.members) {
            boolean mine = !me.isEmpty() && p.uuid.equals(me);
            if (mine && !self) continue;
            boolean talking = s.talking.contains(p.uuid);
            if (only && !talking) continue;
            // muted: my own microphone, or someone I silenced for myself
            out.add(new Row(p.name, talking, mine ? s.muted : s.peer(p.uuid).mute));
        }
        return out;
    }

    /** Hidden while I am not in a room, and while the launcher draws it. */
    @Override
    public boolean active() {
        return Vc.inRoom() && !dev.fzkc.fzhud.feature.LauncherLink.drawsVc();
    }

    /** The launcher's overlay places it (Alt+X), not the HUD editor. */
    @Override
    public boolean movable() { return !dev.fzkc.fzhud.feature.LauncherLink.drawsVc(); }

    @Override
    public String launcherNote() { return dev.fzkc.fzhud.feature.LauncherLink.drawsVc() ? LAUNCHER_NOTE : null; }

    @Override public float width() { return lastW; }
    @Override public float height() { return lastH; }

    /** Discord's red for "muted". */
    public static final int MUTE_RED = 0xFFED4245;

    @Override
    public void draw(float alpha, boolean preview) {
        List<Row> list = rows(preview);
        Vc.State s = Vc.state();
        String title = s != null && s.room != null ? s.room.title : preview ? "Alice の部屋" : "";
        final int pill = ((int) (Math.max(0f, Math.min(1f, (float) pillAlpha.get())) * 255f) << 24) | 0x101A1E;
        float rowH = 12f, gap = 2f, y = 0f, w = 20f;
        for (Row r : list) {
            String name = r.name;
            // muted: a red microphone with a slash after the name (as in Discord)
            float pw = 14f + R.width(name) + (r.muted ? 12f : 0f) + 5f;
            R.rounded(0f, y, pw, rowH, rowH / 2f, R.alpha(pill, alpha));
            // the dot: green while they talk, a dim grey otherwise
            R.rounded(4f, y + 3.5f, 5f, 5f, 2.5f, R.alpha(r.talking ? 0xFF3BD16F : 0x60FFFFFF, alpha));
            R.text(name, 13f, y + 2.5f, R.alpha(r.talking ? 0xFFFFFFFF : 0x99FFFFFF, alpha));
            if (r.muted) dev.fzkc.fzhud.render.Icons.draw("mic_off", 13f + R.width(name) + 2f, y + 1.5f, 9f, R.alpha(MUTE_RED, alpha));
            w = Math.max(w, pw);
            y += rowH + gap;
        }
        if (showHeader.get() && !title.isEmpty()) {
            String head = "VC: " + title;
            // toggle: whether my microphone is switched on
            if (s != null && "toggle".equals(s.mode)) head += s.talkOn ? "  [ON]" : "  [OFF]";
            float pw = R.width(head) + 10f;
            R.rounded(0f, y, pw, rowH, rowH / 2f, R.alpha(pill, alpha));
            R.text(head, 5f, y + 2.5f, R.alpha(0xFF7FD8DC, alpha));
            w = Math.max(w, pw);
            y += rowH;
        } else if (!list.isEmpty()) {
            y -= gap;
        }
        lastW = w;
        lastH = Math.max(1f, y);
    }
}
