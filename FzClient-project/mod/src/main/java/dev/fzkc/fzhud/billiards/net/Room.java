package dev.fzkc.fzhud.billiards.net;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/** A billiards room as the worker last described it (see /bl/poll in worker.js). */
public final class Room {
    public int id, side, round, seq, turn;
    public String code = "", host = "", hostName = "", guest = "", guestName = "", status = "", aim = "", result = "", state;
    public boolean[] online = new boolean[2], away = new boolean[2];

    public static Room from(JsonObject o) {
        if (o == null) return null;
        Room r = new Room();
        r.id = BilliardNet.num(o, "id", 0);
        r.side = BilliardNet.num(o, "side", 0);
        r.round = BilliardNet.num(o, "round", 0);
        r.seq = BilliardNet.num(o, "seq", 0);
        r.turn = BilliardNet.num(o, "turn", 1);
        r.code = BilliardNet.str(o, "code");
        r.host = BilliardNet.str(o, "host");
        r.hostName = BilliardNet.str(o, "host_name");
        r.guest = BilliardNet.str(o, "guest");
        r.guestName = BilliardNet.str(o, "guest_name");
        r.status = BilliardNet.str(o, "status");
        r.aim = BilliardNet.str(o, "aim");
        r.result = BilliardNet.str(o, "result");
        r.state = o.has("state") && !o.get("state").isJsonNull() ? o.get("state").getAsString() : null;
        flags(o, "online", r.online);
        flags(o, "away", r.away);
        return r;
    }

    private static void flags(JsonObject o, String k, boolean[] out) {
        if (!o.has(k) || !o.get(k).isJsonArray()) return;
        JsonArray a = o.getAsJsonArray(k);
        for (int i = 0; i < 2 && i < a.size(); i++) out[i] = a.get(i).getAsBoolean();
    }

    public boolean host() { return side == 0; }

    public boolean hasGuest() { return !guest.isEmpty(); }

    public String myName() { return side == 0 ? hostName : guestName; }

    public String otherName() { return side == 0 ? guestName : hostName; }

    public boolean playing() { return "playing".equals(status); }

    /** The winner side of a finished match from the result ("w:0:win"), -1 when there is none. */
    public int winner() {
        if (!result.startsWith("w:") || result.length() < 3) return -1;
        return result.charAt(2) == '1' ? 1 : 0;
    }

    /** win / resign / leave / forfeit, "" when there is no result. */
    public String reason() {
        int i = result.indexOf(':', 2);
        return result.startsWith("w:") && i > 0 ? result.substring(i + 1) : "";
    }
}
