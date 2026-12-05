package dev.fzkc.fzhud.feature;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * FzClient VC (voice chat) as the launcher last told it. The voice itself, the rooms and the server all live in the
 * launcher; the game only shows this (the VC screen and the HUD) and sends the clicks back through
 * {@link LauncherLink}. The launcher sends the whole state at once ({t:'vc', ...}) while the VC screen is open or
 * while we are in a room, so a state is never patched: each one replaces the last.
 *
 * Only touched on the client thread (LauncherLink hands its lines to the game's scheduled tasks).
 */
public final class Vc {
    private Vc() {}

    public static final int MAX_MEMBERS = 8;

    public static final class Person {
        public final String uuid, name;
        Person(String uuid, String name) { this.uuid = uuid; this.name = name; }
    }

    public static final class Room {
        public String id = "", code = "", title = "";
        public boolean pub;
        public Person owner = new Person("", "");
        public final List<Person> members = new ArrayList<Person>();
    }

    /** One public room of the list. */
    public static final class Listed {
        public String id = "", title = "", owner = "";
        public int count;
    }

    /** My own pending (or denied) request to join a public room. */
    public static final class Request {
        public String room = "", title = "", status = "";
        public boolean denied() { return "denied".equals(status); }
    }

    /** My side of the connection to one member, and how loud I hear them. */
    public static final class Peer {
        public String state = "";
        public boolean mute;
        public int volume = 100;
    }

    public static final class State {
        public boolean enabled, muted, busy;
        /** "toggle" mode: the microphone is switched on. */
        public boolean talkOn;
        public String mode = "ptt";
        public Person me;
        public Room room;
        public final List<Person> requests = new ArrayList<Person>();
        public Request request;
        /** Null: the launcher did not send the list (not asked yet). */
        public List<Listed> rooms;
        public final Set<String> talking = new HashSet<String>();
        public final Map<String, Peer> peers = new HashMap<String, Peer>();
        public String error = "";

        public boolean owner() {
            return room != null && me != null && !me.uuid.isEmpty() && me.uuid.equals(room.owner.uuid);
        }

        public Peer peer(String uuid) {
            Peer p = peers.get(uuid);
            return p != null ? p : NO_PEER;
        }
    }

    private static final Peer NO_PEER = new Peer();

    private static State state;

    /** The last state from the launcher, or null (none yet, or the launcher is gone). */
    public static State state() { return state; }

    /** In a room right now (what the HUD waits for). */
    public static boolean inRoom() {
        State s = state;
        return s != null && s.enabled && s.room != null && LauncherLink.connected();
    }

    /** The launcher went away: what it said no longer holds. */
    static void clear() { state = null; }

    /** {t:'vc', ...} from the launcher. A broken message keeps the last good state. */
    static void receive(JsonObject o) {
        try {
            State s = new State();
            s.enabled = bool(o, "enabled");
            s.muted = bool(o, "muted");
            s.busy = bool(o, "busy");
            s.talkOn = bool(o, "talkOn");
            s.mode = str(o, "mode", "ptt");
            s.error = str(o, "error", "");
            s.me = person(obj(o, "me"));
            JsonObject r = obj(o, "room");
            if (r != null) {
                Room room = new Room();
                room.id = str(r, "id", "");
                room.code = str(r, "code", "");
                room.title = str(r, "title", "");
                room.pub = bool(r, "public");
                Person owner = person(obj(r, "owner"));
                if (owner != null) room.owner = owner;
                for (JsonObject m : objects(r, "members")) {
                    Person p = person(m);
                    if (p != null) room.members.add(p);
                }
                s.room = room;
            }
            for (JsonObject m : objects(o, "requests")) {
                Person p = person(m);
                if (p != null) s.requests.add(p);
            }
            JsonObject q = obj(o, "request");
            if (q != null) {
                Request req = new Request();
                req.room = str(q, "room", "");
                req.title = str(q, "title", "");
                req.status = str(q, "status", "pending");
                s.request = req;
            }
            if (o.has("rooms") && o.get("rooms").isJsonArray()) {
                s.rooms = new ArrayList<Listed>();
                for (JsonObject m : objects(o, "rooms")) {
                    Listed l = new Listed();
                    l.id = str(m, "id", "");
                    l.title = str(m, "title", "");
                    l.owner = str(m, "owner", "");
                    l.count = m.has("count") && m.get("count").isJsonPrimitive() ? m.get("count").getAsInt() : 0;
                    s.rooms.add(l);
                }
            }
            if (o.has("talking") && o.get("talking").isJsonArray()) {
                for (JsonElement e : o.getAsJsonArray("talking")) {
                    if (e.isJsonPrimitive()) s.talking.add(e.getAsString());
                }
            }
            JsonObject peers = obj(o, "peers");
            if (peers != null) {
                for (Map.Entry<String, JsonElement> e : peers.entrySet()) {
                    if (!e.getValue().isJsonObject()) continue;
                    JsonObject j = e.getValue().getAsJsonObject();
                    Peer p = new Peer();
                    p.state = str(j, "state", "");
                    p.mute = bool(j, "mute");
                    if (j.has("volume") && j.get("volume").isJsonPrimitive()) p.volume = Math.max(0, Math.min(200, j.get("volume").getAsInt()));
                    s.peers.put(e.getKey(), p);
                }
            }
            state = s;
        } catch (Exception ignored) {
        }
    }

    // ---------------------------------------------------------------- JSON helpers (missing or null = default)

    private static boolean bool(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonPrimitive() && o.get(k).getAsBoolean();
    }

    private static String str(JsonObject o, String k, String def) {
        return o.has(k) && o.get(k).isJsonPrimitive() ? o.get(k).getAsString() : def;
    }

    private static JsonObject obj(JsonObject o, String k) {
        return o.has(k) && o.get(k).isJsonObject() ? o.getAsJsonObject(k) : null;
    }

    private static List<JsonObject> objects(JsonObject o, String k) {
        if (!o.has(k) || !o.get(k).isJsonArray()) return Collections.emptyList();
        JsonArray a = o.getAsJsonArray(k);
        List<JsonObject> out = new ArrayList<JsonObject>();
        for (JsonElement e : a) if (e.isJsonObject()) out.add(e.getAsJsonObject());
        return out;
    }

    private static Person person(JsonObject o) {
        if (o == null) return null;
        return new Person(str(o, "uuid", ""), str(o, "name", ""));
    }
}
