package dev.fzkc.fzhud.anticheat;

/**
 * The checks of the Overlay's "チート検知" page: the four checks of the Mellow mod, judged the same way (see Checks).
 * Each has a short code (tab badge, nametag mark), a colour and the name shown in alerts (Mellow's name).
 */
public enum Check {
    NOSLOW("NS", "§6", "NoSlow"),
    AUTOBLOCK("AB", "§c", "AutoBlock"),
    EAGLE("EG", "§3", "Eagle"),
    SCAFFOLD("SC", "§d", "Scaffold");

    public static final Check[] ALL = values();

    public final String code, colour, label;

    Check(String code, String colour, String label) {
        this.code = code;
        this.colour = colour;
        this.label = label;
    }
}
