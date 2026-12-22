package dev.fzkc.fzhud.stats;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.Minecraft;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.util.BlockPos;
import net.minecraft.util.ChatComponentText;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * /where name: is that player online on Hypixel, and what are they playing (game, mode, map)? From the official
 * Hypixel API with the key in the Overlay settings: /v2/status for right now, /v2/recentgames for the last games and
 * /v2/player for the last login / logout when they are offline. Players can hide each of these in their own Hypixel
 * API settings; then Hypixel shows them as offline / with no games, and we say so.
 */
public final class PlayerStatus {
    private PlayerStatus() {}

    private static final ExecutorService POOL = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "FzClient-Where");
        t.setDaemon(true);
        return t;
    });

    /** True when /where may run (tester and a Hypixel key); otherwise says why in the chat (once) and returns false. */
    public static boolean canLookUp() {
        Minecraft mc = Minecraft.getMinecraft();
        if (!dev.fzkc.fzhud.integration.FzUsers.tester()) {   // /where stays tester-only (the Watchlist is for everyone now)
            say(mc, "§c" + Lang.t("この機能はテスター以上だけ使えます") + " §8(" + Lang.t("Discord と連携して、テスターのロールが必要です") + ")");
            return false;
        }
        if (StatsApi.hypixelKey().isEmpty()) {
            say(mc, "§c" + Lang.t("Hypixel API キーがありません。Stats Overlay の設定の「Hypixel API キー」に入れると使えます"));
            return false;
        }
        return true;
    }

    /** Looks one player up in the background and writes the answer in the chat. */
    public static void show(String name) {
        Minecraft mc = Minecraft.getMinecraft();
        if (!canLookUp()) return;
        if (!name.matches("\\w{1,16}")) {
            say(mc, "§c" + Lang.t("名前が正しくありません") + ": " + name);
            return;
        }
        say(mc, "§7" + Lang.t("調べています") + ": §f" + name + "§7…");
        POOL.execute(() -> {
            List<String> lines;
            try {
                lines = lookup(name);
            } catch (Http.Status s) {
                lines = Collections.singletonList("§c" + problem(s.code));
            } catch (Exception e) {
                lines = Collections.singletonList("§c" + Lang.t("調べられませんでした") + " §8(" + e.getMessage() + ")");
            }
            final List<String> out = lines;
            mc.addScheduledTask(() -> {
                for (String l : out) say(mc, l);
            });
        });
    }

    private static String problem(int code) {
        if (code == 403) return Lang.t("Hypixel API キーが正しくないか、期限が切れています");
        if (code == 429) return Lang.t("Hypixel API を使いすぎました。少し待ってからもう一度");
        return Lang.t("調べられませんでした") + " §8(Hypixel HTTP " + code + ")";
    }

    private static List<String> lookup(String name) throws Exception {
        List<String> out = new ArrayList<String>();
        UUID id = StatsApi.lookupNameOrThrow(name);
        if (id == null) {
            out.add("§c" + Lang.t("そのプレイヤーはいません") + ": " + name);
            return out;
        }
        String hex = id.toString().replace("-", "");
        String key = StatsApi.hypixelKey();

        // right now
        JsonObject status = obj(Http.get("Hypixel", "https://api.hypixel.net/v2/status?uuid=" + hex, "API-Key", key));
        JsonObject session = status != null && status.has("session") && status.get("session").isJsonObject()
                ? status.getAsJsonObject("session") : null;
        boolean online = session != null && session.has("online") && session.get("online").getAsBoolean();

        // the player's own profile: shown name (right case) and last login / logout
        JsonObject player = null;
        boolean playerLoaded = false;
        try {
            JsonObject p = obj(Http.get("Hypixel", "https://api.hypixel.net/v2/player?uuid=" + hex, "API-Key", key));
            playerLoaded = p != null;
            if (p != null && p.has("player") && p.get("player").isJsonObject()) player = p.getAsJsonObject("player");
        } catch (Http.Status s) {
            if (s.code == 403 || s.code == 429) throw s;
        }
        String shown = player != null && player.has("displayname") ? player.get("displayname").getAsString() : name;
        if (player == null && playerLoaded && !online) {
            out.add("§f" + shown + " §7" + Lang.t("は Hypixel に来たことがありません"));
            return out;
        }

        if (online) {
            String type = str(session, "gameType"), mode = str(session, "mode"), map = str(session, "map");
            StringBuilder sb = new StringBuilder("§a● §f").append(shown).append(" §a").append(Lang.t("オンライン"));
            out.add(sb.toString());
            boolean lobby = mode == null || mode.equalsIgnoreCase("LOBBY");
            StringBuilder what = new StringBuilder("§8 ▸ §7").append(Lang.t("今")).append(": §f").append(gameName(type));
            if (lobby) what.append(" §7").append(Lang.t("ロビー"));
            else what.append(" §b").append(modeName(type, mode));
            if (map != null && !map.isEmpty()) what.append(" §8· §e").append(map);
            out.add(what.toString());
        } else {
            out.add("§8● §f" + shown + " §7" + Lang.t("オフライン"));
            long login = num(player, "lastLogin"), logout = num(player, "lastLogout");
            if (logout > 0 && logout >= login) {
                out.add("§8 ▸ §7" + Lang.t("最後に抜けた") + ": §f" + ago(logout));
            } else if (login == 0 && logout == 0) {
                // no login times = the player hid their online status: /v2/status says offline either way
                out.add("§8 ▸ §7" + Lang.t("オンライン状況を API で隠している人は、いつもオフラインに見えます"));
            } else if (login > logout) {
                // logged in after the last logout but status says offline: status is hidden, they may well be on
                out.add("§8 ▸ §7" + Lang.t("最後に入った") + ": §f" + ago(login) + " §8(" + Lang.t("状況を隠しているので、本当はオンラインかも") + ")");
            }
        }

        // the last few games (often shows the map and how long ago, even when the status is hidden)
        try {
            JsonObject rg = obj(Http.get("Hypixel", "https://api.hypixel.net/v2/recentgames?uuid=" + hex, "API-Key", key));
            JsonArray games = rg != null && rg.has("games") && rg.get("games").isJsonArray() ? rg.getAsJsonArray("games") : null;
            if (games != null && games.size() > 0) {
                out.add("§8 ▸ §7" + Lang.t("最近の試合") + ":");
                int n = 0;
                for (JsonElement el : games) {
                    if (!el.isJsonObject() || n >= 3) break;
                    JsonObject g = el.getAsJsonObject();
                    String type = str(g, "gameType"), mode = str(g, "mode"), map = str(g, "map");
                    long start = num(g, "date"), end = num(g, "ended");
                    StringBuilder sb = new StringBuilder("§8    · §f").append(gameName(type));
                    if (mode != null) sb.append(" §b").append(modeName(type, mode));
                    if (map != null && !map.isEmpty()) sb.append(" §8· §e").append(map);
                    if (end == 0) sb.append(" §8(§a").append(Lang.t("プレイ中")).append("§8, ").append(ago(start)).append(" ").append(Lang.t("から")).append(")");
                    else sb.append(" §8(").append(ago(end)).append(", ").append(minutes(end - start)).append(")");
                    out.add(sb.toString());
                    n++;
                }
            } else if (games != null) {
                out.add("§8 ▸ §7" + Lang.t("最近の試合はありません（隠しているか、3日以上遊んでいない）"));
            }
        } catch (Http.Status s) {
            if (s.code == 429) out.add("§8 ▸ §c" + problem(429));
        }
        return out;
    }

    // ------------------------------------------------------------------ names

    private static final Map<String, String> GAMES = new HashMap<String, String>();
    private static final Map<String, String> BW_MODES = new HashMap<String, String>();
    static {
        String[][] g = {
                {"BEDWARS", "Bed Wars"}, {"SKYWARS", "SkyWars"}, {"DUELS", "Duels"}, {"MURDER_MYSTERY", "Murder Mystery"},
                {"BUILD_BATTLE", "Build Battle"}, {"TNTGAMES", "TNT Games"}, {"ARCADE", "Arcade"}, {"PIT", "The Pit"},
                {"SKYBLOCK", "SkyBlock"}, {"HOUSING", "Housing"}, {"MAIN", "Main"}, {"UHC", "UHC"}, {"SURVIVAL_GAMES", "Blitz SG"},
                {"WALLS3", "Mega Walls"}, {"PROTOTYPE", "Prototype"}, {"WOOL_GAMES", "Wool Games"}, {"SPEED_UHC", "Speed UHC"},
                {"MCGO", "Cops and Crims"}, {"BATTLEGROUND", "Warlords"}, {"SUPER_SMASH", "Smash Heroes"}, {"LEGACY", "Classic"},
                {"REPLAY", "Replay"}, {"LIMBO", "Limbo"}, {"IDLE", "Limbo"}, {"TOURNAMENT", "Tournament Hall"},
        };
        for (String[] x : g) GAMES.put(x[0], x[1]);
        String[][] b = {
                {"EIGHT_ONE", "Solo"}, {"EIGHT_TWO", "Doubles"}, {"FOUR_THREE", "3v3v3v3"}, {"FOUR_FOUR", "4v4v4v4"},
                {"TWO_FOUR", "4v4"}, {"CASTLE", "Castle"},
        };
        for (String[] x : b) BW_MODES.put(x[0], x[1]);
    }

    static String gameName(String type) {
        if (type == null) return "?";
        String n = GAMES.get(type.toUpperCase(Locale.ROOT));
        return n != null ? n : title(type);
    }

    /** "BEDWARS_EIGHT_TWO" -> "Doubles", "DUELS_SUMO_DUEL" -> "Sumo Duel", "solo_insane" -> "Solo Insane". */
    static String modeName(String type, String mode) {
        String m = mode.toUpperCase(Locale.ROOT);
        if (type != null && m.startsWith(type.toUpperCase(Locale.ROOT) + "_")) m = m.substring(type.length() + 1);
        if (m.startsWith("BEDWARS_")) m = m.substring(8);
        if (m.startsWith("DUELS_")) m = m.substring(6);
        for (Map.Entry<String, String> e : BW_MODES.entrySet()) {
            if (m.equals(e.getKey())) return e.getValue();
            if (m.startsWith(e.getKey() + "_")) return e.getValue() + " " + title(m.substring(e.getKey().length() + 1));   // dreams: EIGHT_TWO_RUSH
        }
        return title(m);
    }

    private static String title(String s) {
        StringBuilder sb = new StringBuilder();
        for (String w : s.toLowerCase(Locale.ROOT).split("_")) {
            if (w.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return sb.toString();
    }

    private static String ago(long at) {
        long s = Math.max(0, (System.currentTimeMillis() - at) / 1000);
        if (s < 60) return Lang.english() ? s + "s ago" : s + "秒前";
        long m = s / 60;
        if (m < 60) return Lang.english() ? m + "m ago" : m + "分前";
        long h = m / 60;
        if (h < 48) return Lang.english() ? h + "h ago" : h + "時間前";
        long d = h / 24;
        return Lang.english() ? d + "d ago" : d + "日前";
    }

    private static String minutes(long ms) {
        long m = Math.max(1, Math.round(ms / 60000.0));
        return Lang.english() ? m + " min" : m + "分";
    }

    private static JsonObject obj(String body) {
        JsonElement e = new JsonParser().parse(body);
        return e.isJsonObject() ? e.getAsJsonObject() : null;
    }

    private static String str(JsonObject o, String k) {
        return o != null && o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : null;
    }

    private static long num(JsonObject o, String k) {
        try {
            return o != null && o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsLong() : 0;
        } catch (RuntimeException e) {
            return 0;
        }
    }

    private static void say(Minecraft mc, String text) {
        if (mc.thePlayer == null) return;
        mc.thePlayer.addChatMessage(new ChatComponentText("§8[§bWhere§8]§r " + text));
    }

    // ------------------------------------------------------------------ /where

    public static class Command extends CommandBase {
        @Override public String getCommandName() { return "where"; }

        @Override public List<String> getCommandAliases() { return Collections.singletonList("fzwhere"); }

        @Override public String getCommandUsage(ICommandSender sender) { return "/where <name>"; }

        @Override public int getRequiredPermissionLevel() { return 0; }

        @Override public boolean canCommandSenderUseCommand(ICommandSender sender) { return true; }

        @Override
        public List<String> addTabCompletionOptions(ICommandSender sender, String[] args, BlockPos pos) {
            if (args.length != 1 || !dev.fzkc.fzhud.integration.FzUsers.tester()) return null;   // tester-only
            List<String> names = dev.fzkc.fzhud.feature.Watchlist.names();
            Minecraft mc = Minecraft.getMinecraft();
            if (mc.thePlayer != null && mc.thePlayer.sendQueue != null) {
                for (net.minecraft.client.network.NetworkPlayerInfo i : mc.thePlayer.sendQueue.getPlayerInfoMap()) {
                    String n = i.getGameProfile().getName();
                    if (n != null && n.matches("\\w{1,16}") && !names.contains(n)) names.add(n);
                }
            }
            return getListOfStringsMatchingLastWord(args, names.toArray(new String[0]));
        }

        @Override
        public void processCommand(ICommandSender sender, String[] args) {
            Minecraft mc = Minecraft.getMinecraft();
            if (args.length == 0) {
                say(mc, "§7/where <" + Lang.t("名前") + ">  §8|  §7/watch where  §8(" + Lang.t("ウォッチリストの全員") + ")");
                return;
            }
            show(args[0]);
        }
    }
}
