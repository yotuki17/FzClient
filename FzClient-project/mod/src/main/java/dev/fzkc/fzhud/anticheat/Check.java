package dev.fzkc.fzhud.anticheat;

/**
 * The cheat checks of the Overlay's "チート検知" page. Each has a short code (tab badge, nametag mark), a colour,
 * a Japanese name (translated with Lang.t), how many violations are needed before the player is flagged and how
 * fast one violation fades (ticks per 1 violation).
 */
public enum Check {
    AUTOBLOCK("AB", "§c", "オートブロック", 2, 1200),
    NOSLOW("NS", "§6", "ノースロー", 2, 900),
    SCAFFOLD("SC", "§d", "スキャフォールド", 2, 1200),
    /** Eagle / legit-scaffold assists: 1-2 tick crouch taps with the block placed right on the release, again and again. */
    EAGLE("EG", "§3", "自動しゃがみ (Eagle)", 2, 1200),
    OMNISPRINT("OS", "§e", "全方向ダッシュ", 3, 600),
    /** Judged on a ratio of the user's own hits (see Checks.velocity): one violation flags. */
    VELOCITY("VL", "§f", "ノックバック無効", 1, 0),
    SPEED("SP", "§a", "スピード", 3, 400),
    FLY("FL", "§b", "フライ", 2, 1200),
    KILLAURA("KA", "§c", "キルオーラ", 2, 1200);

    public static final Check[] ALL = values();

    public final String code, colour, ja;
    final int need, decay;

    Check(String code, String colour, String ja, int need, int decay) {
        this.code = code;
        this.colour = colour;
        this.ja = ja;
        this.need = need;
        this.decay = decay;
    }
}
