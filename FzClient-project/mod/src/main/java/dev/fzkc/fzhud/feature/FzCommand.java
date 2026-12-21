package dev.fzkc.fzhud.feature;

import dev.fzkc.fzhud.util.Lang;
import net.minecraft.client.Minecraft;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.event.ClickEvent;
import net.minecraft.event.HoverEvent;
import net.minecraft.util.BlockPos;
import net.minecraft.util.ChatComponentText;
import net.minecraft.util.ChatStyle;

import java.util.List;

/**
 * /fz         opens the FzClient menu
 * /fz hud     opens the HUD editor
 * /fz help    lists FzClient's commands in the chat (click one to put it in the chat box)
 */
public class FzCommand extends CommandBase {
    /** Command, what to type after it, what it does (Japanese, translated when shown). */
    private static final String[][] COMMANDS = {
            {"/fz", "", "FzClient のメニューを開く"},
            {"/fz hud", "", "HUD の位置と大きさを変える画面を開く"},
            {"/fz help", "", "このリストを出す"},
            {"/fz billiards", "", "ビリヤード（ロビー限定）"},
            {"/pv", "[名前] [bw|duels|tnttag|bowspleef|mm] [total|daily|weekly|monthly]", "統計を見る。/fzstats・/fzs でも同じ"},
            {"/refresh", "", "オーバーレイの統計・タグ・ping を読み込み直す"},
            {"/rq", "", "同じゲームにもう一度入る・Hypixel"},
            {"/where", "<名前>", "その人がオンラインか、何をしているか（ゲーム・モード・マップ）・Hypixel API キーが必要・テスター以上"},
            {"/watch", "<add|remove|note|list|import> [名前] [メモ]", "ウォッチリスト・選んだ人がロビーや試合にいたら知らせる・タブと /pv に [WL]"},
            {"/tagignore", "<add|remove|list> [名前]", "その人のタグ通知を出さない（/pv では出る）"},
            {"/tr", "[en|ja|ko|zh|...] メッセージ", "メッセージを翻訳して送る"},
            {"/jdict", "<add|keep|remove|list|open> [打つ字] [変換後]", "ローマ字変換の辞書（例: /jdict add kusa 草）"},
            {"/fzlink", "<6桁のコード>", "Discord の FzClient bot と連携する"},
            {"/fzrelay", "test", "Party Relay を試す・Discord の Webhook"},
            {"/fzhistory", "[chat]", "最近使ったコマンド・chat なら送ったメッセージ"},
            {"/chatlog", "", "チャットのログのフォルダを開く"},
            {"/pdenick", "<nick> <パーティメンバー | reset>", "ニックの本名を自分で決める・消す"},
            {"/fzvc", "<ブラウザのURL> | reset", "Discord VC の認証・Windows"},
    };

    @Override public String getCommandName() { return "fz"; }

    @Override public String getCommandUsage(ICommandSender sender) { return "/fz [hud|help|billiards]"; }

    @Override public int getRequiredPermissionLevel() { return 0; }

    @Override public boolean canCommandSenderUseCommand(ICommandSender sender) { return true; }

    @Override
    public List<String> addTabCompletionOptions(ICommandSender sender, String[] args, BlockPos pos) {
        return args.length == 1 ? getListOfStringsMatchingLastWord(args, "hud", "help", "billiards") : null;
    }

    @Override
    public void processCommand(ICommandSender sender, String[] args) {
        Minecraft mc = Minecraft.getMinecraft();
        String sub = args.length == 0 ? "" : args[0].toLowerCase(java.util.Locale.ROOT);
        if (sub.isEmpty() || sub.equals("menu")) {
            // opened once the chat has closed (the chat closes itself right after a command)
            dev.fzkc.fzhud.stats.StatsCommand.pendingScreen = new dev.fzkc.fzhud.gui.ModsScreen(null);
        } else if (sub.equals("hud") || sub.equals("edit")) {
            if (mc.theWorld != null) dev.fzkc.fzhud.stats.StatsCommand.pendingScreen = new dev.fzkc.fzhud.gui.EditScreen(null);
        } else if (sub.equals("billiards") || sub.equals("bil")) {
            dev.fzkc.fzhud.billiards.client.BilliardSession.openMenuFromCommand();
        } else {
            help(mc);
        }
    }

    private static void help(Minecraft mc) {
        if (mc.ingameGUI == null) return;
        mc.ingameGUI.getChatGUI().printChatMessage(new ChatComponentText(
                "§b[FzClient] §7" + Lang.t("FzClient のコマンド・クリックでチャット欄に入れる")));
        for (String[] c : COMMANDS) {
            if (c[0].equals("/fzvc") && !dev.fzkc.fzhud.util.Os.WIN) continue;   // Discord VC is Windows only
            String args = c[1].isEmpty() ? "" : " §7" + Lang.t(c[1]);
            ChatComponentText line = new ChatComponentText("§8 ▸ §b" + c[0] + args + " §8- §f" + Lang.t(c[2]));
            String fill = c[1].isEmpty() ? c[0] : c[0] + " ";
            line.setChatStyle(new ChatStyle()
                    .setChatClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, fill))
                    .setChatHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new ChatComponentText(Lang.t("クリックでチャット欄に入れる")))));
            mc.ingameGUI.getChatGUI().printChatMessage(line);
        }
    }
}
