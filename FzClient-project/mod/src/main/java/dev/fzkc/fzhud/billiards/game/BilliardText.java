package dev.fzkc.fzhud.billiards.game;

/**
 * Every Japanese rule / status text of the billiards game goes through here, so the game logic itself does not
 * need the mod's classes (Lang is only reached at runtime, and a missing Lang leaves the Japanese as it is).
 */
public final class BilliardText {
    private BilliardText() {}

    public static final String[] TEAM_NAMES = {"赤チーム", "青チーム"};
    public static final String[] TEAM_COLORS = {"§c", "§9"};

    public static String t(String s) {
        try {
            return dev.fzkc.fzhud.util.Lang.t(s);
        } catch (Throwable e) {
            return s;
        }
    }

    public static String f(String template, Object... args) {
        String s = t(template);
        for (int i = 0; i < args.length; i++) s = s.replace("{" + i + "}", String.valueOf(args[i]));
        return s;
    }

    public static String team(int team) {
        return TEAM_COLORS[team] + t(TEAM_NAMES[team]);
    }

    public static String group(BilliardGame.Group g) {
        return g.color + t(g.label);
    }
}
