package dev.fzkc.fzhud;

import dev.fzkc.fzhud.chat.Translator;

import dev.fzkc.fzhud.config.BoolSetting;
import dev.fzkc.fzhud.config.ChoiceSetting;
import dev.fzkc.fzhud.config.ColorSetting;
import dev.fzkc.fzhud.config.HeaderSetting;
import dev.fzkc.fzhud.config.Module;
import dev.fzkc.fzhud.config.Module.Category;
import dev.fzkc.fzhud.config.SliderSetting;
import dev.fzkc.fzhud.config.TextSetting;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** All non-HUD features and their settings. HUD elements register themselves in FzHud.elements. */
public final class Modules {
    private Modules() {}

    // ---- Toggle Sprint / Sneak
    public static final Module sprint = new Module("togglesprint", "Toggle Sprint", Category.PVP,
            "ダッシュ・しゃがみ切替", true);
    public static final BoolSetting sprintToggle = sprint.add(new BoolSetting("sprint", "ダッシュを切り替え式にする", true));
    public static final BoolSetting sneakToggle = sprint.add(new BoolSetting("sneak", "しゃがみを切り替え式にする・キーは 操作設定 → FzClient の Toggle Sneak で決める", true));
    /** Vanilla 1.8.9 ignores a key held while a menu was open: closing the inventory with Shift held did not sneak. */
    public static final BoolSetting sneakAfterGui = sprint.add(new BoolSetting("sneakaftergui", "Shift を押したままインベントリを閉じたらしゃがむ", true));

    // ---- Fullbright
    public static final Module fullbright = new Module("fullbright", "Fullbright", Category.VISUAL,
            "暗い場所でも明るく見える", true).keywords("Lighting", "Brightness");
    /** 0 = raise the gamma (plain game), 1 = act as if Night Vision were on (works with shader packs too). */
    public static final ChoiceSetting fullbrightMode = fullbright.add(new ChoiceSetting("mode", "明るくする方法", 0,
            "ガンマ（影MODなし向け）", "暗視の効果（影MODでも効く）"));
    public static final SliderSetting brightness = fullbright.add(new SliderSetting("level", "明るさ（ガンマの時）", 1, 100, 1, 100, "x"));
    // (a second "gamma" slider was never used: removed, so only one brightness slider is left; saved settings that
    //  still have "gamma" load as before, the unknown key is skipped)

    // ---- TNT Timer
    public static final Module tnt = new Module("tnttimer", "TNT Timer", Category.VISUAL,
            "TNTの残り時間を表示", true);
    public static final SliderSetting tntDecimals = tnt.add(new SliderSetting("decimals", "小数の桁数", 0, 2, 1, 2, ""));
    public static final SliderSetting tntScale = tnt.add(new SliderSetting("scale", "大きさ", 0.5, 2.0, 0.1, 1.0, "x"));
    public static final BoolSetting tntColorByTime = tnt.add(new BoolSetting("timecolor", "残り時間で色を変える", true));
    public static final ColorSetting tntColor = tnt.add(new ColorSetting("color", "文字の色", 0xFFFFFFFF));
    public static final SliderSetting tntBgOpacity = tnt.add(new SliderSetting("bgopacity", "背景の濃さ", 0, 100, 5, 50, "%"));
    public static final BoolSetting tntShadow = tnt.add(new BoolSetting("shadow", "文字に影をつける", true));
    public static final SliderSetting tntRange = tnt.add(new SliderSetting("range", "表示する距離", 8, 128, 8, 64, "m"));

    // ---- Animations
    public static final Module animations = new Module("animations", "Animations", Category.PVP,
            "1.7風の動きとしゃがみ", true).keywords("1.7 Visuals", "OldAnimations");
    public static final BoolSetting animBlockHit = animations.add(new BoolSetting("blockhit", "ブロックヒット（ガード中も腕振り）", true));
    public static final BoolSetting rightPriority = animations.add(new BoolSetting("rightprio", "左クリック中も右クリックを優先", true));
    public static final BoolSetting animBlockHitBlock = animations.add(new BoolSetting("blockhitblock", "ガード中にブロックを叩くと腕を振る", true));
    public static final BoolSetting animBlockPose = animations.add(new BoolSetting("blockpose", "ガード中の腕の形を補正（三人称）", true));
    public static final SliderSetting animBlockDepth = animations.add(new SliderSetting("blockdepth", "ガードの深さ（三人称）", 0.0, 1.0, 0.05, 0.7, ""));
    public static final SliderSetting animOtherSwing = animations.add(new SliderSetting("otherswing", "他プレイヤーの腕振りの大きさ", 0.1, 1.0, 0.05, 0.3, "x"));
    public static final BoolSetting animHitColor = animations.add(new BoolSetting("hitcolor", "殴られた時に色を付ける（オフで赤くならない）", true));
    public static final ColorSetting animHitColorRgb = animations.add(new ColorSetting("hitcolorrgb", "殴られた時の色", 0xFFFF0000));
    public static final SliderSetting animHitColorAlpha = animations.add(new SliderSetting("hitcoloralpha", "殴られた時の色の濃さ", 0.05, 1.0, 0.05, 0.3, ""));
    public static final BoolSetting animEat = animations.add(new BoolSetting("eat", "食べる・飲む時も腕を振る", true));
    public static final BoolSetting animBow = animations.add(new BoolSetting("bow", "弓を引く時も腕を振る", true));
    public static final SliderSetting animSwingSpeed = animations.add(new SliderSetting("swingspeed", "腕振りの速さ", 0.5, 2.0, 0.05, 1.0, "x"));
    public static final BoolSetting smoothSneak = animations.add(new BoolSetting("smoothsneak", "なめらかにしゃがむ", true));
    public static final SliderSetting sneakDepth = animations.add(new SliderSetting("sneakdepth", "しゃがみの深さ", 0.0, 0.40, 0.01, 0.08, " ブロック"));
    public static final SliderSetting sneakSpeed = animations.add(new SliderSetting("sneakspeed", "しゃがみの速さ", 2, 40, 1, 14, ""));

    // ---- Item Physics
    public static final Module itemPhysics = new Module("itemphysics", "Item Physics", Category.VISUAL,
            "落ちたアイテムを平らに", true);
    public static final SliderSetting physicsSpin = itemPhysics.add(new SliderSetting("spin", "落下中の回転の速さ", 0.0, 3.0, 0.1, 1.0, "x"));

    // ---- Nametags
    public static final Module nametags = new Module("nametags", "Nametags", Category.VISUAL,
            "ネームタグの見た目を変更", false).keywords("1.21", "Modern", "Latest", "最新版");
    /**
     * 0 = drawn like the latest Minecraft (1.21.2 and later, see feature/Nametags), 1 = the bubble set up below.
     * Configs and share codes from before this setting get 1 when their bubble differs from the old defaults
     * (util/Relayout.nametagStyle).
     */
    public static final ChoiceSetting tagStyle = nametags.add(new ChoiceSetting("style", "見た目", 0, "最新版", "カスタム"));
    public static final BoolSetting tagSelf = nametags.add(new BoolSetting("self", "F5で自分の名前も表示", false));
    public static final BoolSetting tagFzIcon = nametags.add(new BoolSetting("fzicon", "FzClient ユーザーの名前にアイコン", true));
    public static final HeaderSetting tagCustomHead = nametags.add(new HeaderSetting("h_custom", "見た目が「カスタム」の時の設定"));
    /** 0 = the colour below, 1 = the player's team colour (the colour below when they have none). */
    public static final ChoiceSetting tagBgMode = nametags.add(new ChoiceSetting("bgmode", "背景の色の決め方", 0, "決めた色", "チームの色"));
    public static final ColorSetting tagBgColor = nametags.add(new ColorSetting("bgcolor", "背景の色", 0xFF000000));
    public static final SliderSetting tagTeamBright = nametags.add(new SliderSetting("teambright", "チームの色の明るさ", 0.3, 1.5, 0.05, 0.5, "x"));
    public static final SliderSetting tagOpacity = nametags.add(new SliderSetting("opacity", "背景の濃さ", 0, 100, 1, 33, "%"));
    public static final SliderSetting tagRadius = nametags.add(new SliderSetting("radius", "角の丸さ（0で四角）", 0, 5, 0.5, 3, ""));
    public static final BoolSetting tagBorder = nametags.add(new BoolSetting("border", "枠線を表示", false));
    public static final ColorSetting tagBorderColor = nametags.add(new ColorSetting("bordercolor", "枠線の色", 0xFF5CE1E6));
    public static final SliderSetting tagBorderAlpha = nametags.add(new SliderSetting("borderalpha", "枠線の濃さ", 0, 1, 0.05, 0.8, ""));
    public static final SliderSetting tagBorderWidth = nametags.add(new SliderSetting("borderwidth", "枠線の太さ", 0.5, 4, 0.25, 1, ""));
    public static final BoolSetting tagShadow = nametags.add(new BoolSetting("shadow", "文字に影をつける", false));
    static {
        nametags.keywordFor("1.21", tagStyle).keywordFor("Modern", tagStyle).keywordFor("Latest", tagStyle).keywordFor("最新版", tagStyle);
    }
    // (Levelhead was a section of Nametags until 2.0.9: a module of its own now, see levelheadMod; util/Relayout moves saved values)

    // ---- Saturation
    public static final Module saturation = new Module("saturation", "Saturation", Category.HUD,
            "隠し満腹度を表示", true);
    public static final SliderSetting satOpacity = saturation.add(new SliderSetting("opacity", "枠の濃さ", 10, 100, 1, 90, "%"));
    public static final ColorSetting satColor = saturation.add(new ColorSetting("colorhex", "枠の色", 0xFFFFD84A));

    // ---- F3 Screen
    public static final Module debugScreen = new Module("debugscreen", "Custom F3", Category.VISUAL,
            "F3（デバッグ画面）をパネルにまとめて見やすくする", true).keywords("F3 Screen", "F3 Display", "F3 Menu");
    public static final dev.fzkc.fzhud.config.PageSetting debugPageLook = debugScreen.add(new dev.fzkc.fzhud.config.PageSetting("p_look", "見た目"));
    public static final BoolSetting debugSimple = debugScreen.add(new BoolSetting("simple", "よく使う行だけ表示（座標・向き・FPS など）", false));
    public static final BoolSetting debugRight = debugScreen.add(new BoolSetting("right", "右側（メモリ・PC・ブロック情報）を表示", true));
    public static final BoolSetting debugColor = debugScreen.add(new BoolSetting("color", "項目名と FPS に色を付ける", true));
    public static final BoolSetting debugShadow = debugScreen.add(new BoolSetting("shadow", "文字に影を付ける", true));
    public static final SliderSetting debugScale = debugScreen.add(new SliderSetting("scale", "文字の大きさ", 50, 100, 5, 100, "%"));
    public static final SliderSetting debugBg = debugScreen.add(new SliderSetting("bg", "背景の濃さ", 0, 100, 5, 70, "%"));
    public static final ChoiceSetting debugStyle = debugScreen.add(new ChoiceSetting("style", "スタイル", 0,
            "パネル（まとまりごとに角丸の背景）", "1 行ずつ背景（いつもの F3 風）", "背景なし（文字だけ）"));
    public static final SliderSetting debugRadius = debugScreen.add(new SliderSetting("radius", "角の丸さ（0で四角）", 0, 8, 0.5, 3, ""));
    public static final ColorSetting debugBgColor = debugScreen.add(new ColorSetting("bgcolor", "背景の色", 0xFF0B0F14));
    public static final ColorSetting debugTextColor = debugScreen.add(new ColorSetting("textcolor", "文字の色", 0xFFFFFFFF));
    public static final BoolSetting debugNameAccent = debugScreen.add(new BoolSetting("nameaccent", "項目名をアクセント色にする", true));
    public static final ColorSetting debugNameColor = debugScreen.add(new ColorSetting("namecolor", "項目名の色（アクセント色を使わない時）", 0xFF5CE1E6));
    public static final BoolSetting debugFpsColor = debugScreen.add(new BoolSetting("fpscolor", "FPS を速さで色分け（緑・黄・赤）", true));
    // which lines are shown (DebugScreen sorts every line into one of these)
    public static final dev.fzkc.fzhud.config.PageSetting debugPageLines = debugScreen.add(new dev.fzkc.fzhud.config.PageSetting("p_lines", "表示する行"));
    public static final HeaderSetting debugHeadLeft = debugScreen.add(new HeaderSetting("h_left", "左側"));
    public static final BoolSetting debugLVersion = debugScreen.add(new BoolSetting("l_version", "Minecraft のバージョン", true));
    public static final BoolSetting debugLFps = debugScreen.add(new BoolSetting("l_fps", "FPS", true));
    public static final BoolSetting debugLRender = debugScreen.add(new BoolSetting("l_render", "描画の詳細（C: E: P: など）", true));
    public static final BoolSetting debugLXyz = debugScreen.add(new BoolSetting("l_xyz", "座標（XYZ）", true));
    public static final BoolSetting debugLBlock = debugScreen.add(new BoolSetting("l_block", "足元のブロック（Block）", true));
    public static final BoolSetting debugLChunk = debugScreen.add(new BoolSetting("l_chunk", "チャンク（Chunk）", true));
    public static final BoolSetting debugLFacing = debugScreen.add(new BoolSetting("l_facing", "向き（Facing）", true));
    public static final BoolSetting debugLBiome = debugScreen.add(new BoolSetting("l_biome", "バイオーム（Biome）", true));
    public static final BoolSetting debugLLight = debugScreen.add(new BoolSetting("l_light", "明るさ（Light）", true));
    public static final BoolSetting debugLDifficulty = debugScreen.add(new BoolSetting("l_difficulty", "地域の難易度（Local Difficulty）", true));
    public static final BoolSetting debugLShader = debugScreen.add(new BoolSetting("l_shader", "シェーダー", true));
    public static final BoolSetting debugLOther = debugScreen.add(new BoolSetting("l_other", "その他（ほかの MOD の行など）", true));
    public static final HeaderSetting debugHeadRight = debugScreen.add(new HeaderSetting("h_right", "右側"));
    public static final BoolSetting debugRJava = debugScreen.add(new BoolSetting("r_java", "Java", true));
    public static final BoolSetting debugRMem = debugScreen.add(new BoolSetting("r_mem", "メモリ（Mem・Allocated）", true));
    public static final BoolSetting debugRNative = debugScreen.add(new BoolSetting("r_native", "Native・GC（OptiFine）", true));
    public static final BoolSetting debugRCpu = debugScreen.add(new BoolSetting("r_cpu", "CPU", true));
    public static final BoolSetting debugRDisplay = debugScreen.add(new BoolSetting("r_display", "画面と GPU（Display）", true));
    public static final BoolSetting debugRMods = debugScreen.add(new BoolSetting("r_mods", "Forge・OptiFine・MOD の数", true));
    public static final BoolSetting debugRTarget = debugScreen.add(new BoolSetting("r_target", "見ているブロックの情報", true));
    public static final BoolSetting debugROther = debugScreen.add(new BoolSetting("r_other", "その他（ほかの MOD の行など）", true));

    // ---- Motion Blur
    public static final Module motionBlur = new Module("motionblur", "Motion Blur", Category.VISUAL,
            "画面に残像をつける", true);
    public static final SliderSetting blurStrength = motionBlur.add(new SliderSetting("strength", "強さ", 10, 90, 1, 50, "%"));

    // ---- No loading screen when switching servers / lobbies
    public static final Module noLoading = new Module("noloading", "No Loading Screen", Category.SERVER,
            "ワールド移動の読込画面を省略", true).keywords("Fast World Swap");
    public static final BoolSetting noLoadingTerrain = noLoading.add(new BoolSetting("terrain", "「地形をダウンロード中」の画面を出さない", true));
    public static final BoolSetting noLoadingFlash = noLoading.add(new BoolSetting("flash", "切り替え時の一瞬の暗転を出さない", true));
    /** feature/WorldSwapHold: a server move compiles the shaders once instead of twice. */
    public static final BoolSetting noLoadingShaderHold = noLoading.add(new BoolSetting("shaderhold", "シェーダー使用時、移動途中の仮のワールドを描かない（シェーダーの読み込み直しを減らす）", true));

    // ---- Time changer
    public static final Module timeChanger = new Module("timechanger", "Time Changer", Category.VISUAL,
            "時間・天気を自分だけ変更", false);
    public static final ChoiceSetting timeMode = timeChanger.add(new ChoiceSetting("mode", "モード", 0, "時刻を固定", "速く・遅く進める", "現実の時刻に合わせる"));
    public static final SliderSetting timeHour = timeChanger.add(new SliderSetting("hour", "時刻（固定モード）", 0, 24, 0.25, 12, "時"));
    public static final SliderSetting timeSpeed = timeChanger.add(new SliderSetting("speed", "進む速さ（速く・遅くモード）", 0, 20, 0.25, 2, "x"));
    public static final BoolSetting timeNoRain = timeChanger.add(new BoolSetting("norain", "雨・雷を止める", false));

    // ---- Color Grading (feature/ColorGrading): one light full-screen pass after the world, before the HUD
    public static final Module colorGrade = new Module("colorgrade", "Color Grading", Category.VISUAL,
            "画面の明るさ・コントラスト・色合いを調整（影MODなしでも軽い）", false).keywords("Color Saturation");
    public static final dev.fzkc.fzhud.config.PageSetting gradePageMain = colorGrade.add(new dev.fzkc.fzhud.config.PageSetting("p_main", "基本"));
    public static final ChoiceSetting gradePreset = colorGrade.add(new ChoiceSetting("preset", "プリセット", 1,
            "標準", "くっきり", "鮮やか", "映画風", "暖かい", "寒い", "カスタム"));
    public static final HeaderSetting gradeNote = colorGrade.add(new HeaderSetting("h_note", "シェーダー使用中は自動でオフ"));
    public static final dev.fzkc.fzhud.config.PageSetting gradePageCustom = colorGrade.add(new dev.fzkc.fzhud.config.PageSetting("p_custom", "カスタム"));
    public static final HeaderSetting gradeCustomHead = colorGrade.add(new HeaderSetting("h_custom", "プリセットが「カスタム」の時の値"));
    public static final SliderSetting gradeExposure = colorGrade.add(new SliderSetting("exposure", "露出", -2, 2, 0.05, 0, "EV"));
    public static final SliderSetting gradeBright = colorGrade.add(new SliderSetting("bright", "明るさ", -50, 50, 1, 0, ""));
    public static final SliderSetting gradeContrast = colorGrade.add(new SliderSetting("contrast", "コントラスト", 50, 150, 1, 100, "%"));
    public static final SliderSetting gradeGamma = colorGrade.add(new SliderSetting("gamma", "ガンマ（中間の明るさ）", 0.5, 2.0, 0.05, 1.0, "x"));
    public static final SliderSetting gradeSat = colorGrade.add(new SliderSetting("sat", "彩度", 0, 200, 1, 100, "%"));
    public static final SliderSetting gradeVib = colorGrade.add(new SliderSetting("vib", "自然な彩度（くすんだ色だけ強める）", -100, 100, 1, 0, "%"));
    public static final SliderSetting gradeTemp = colorGrade.add(new SliderSetting("temp", "色温度（＋で暖かい）", -100, 100, 1, 0, ""));
    public static final SliderSetting gradeTint = colorGrade.add(new SliderSetting("tint", "色かぶり（＋でマゼンタ）", -100, 100, 1, 0, ""));
    public static final SliderSetting gradeVignette = colorGrade.add(new SliderSetting("vignette", "周辺減光", 0, 100, 1, 0, "%"));
    public static final SliderSetting gradeSharpen = colorGrade.add(new SliderSetting("sharpen", "シャープ", 0, 100, 1, 0, "%"));

    // ---- Borderless fullscreen (F11)
    public static final Module borderless = new Module("borderless", "Borderless Fullscreen", Category.UTILITY,
            "F11を枠なし全画面に", true);

    // ---- Windows key off while the game has the focus
    public static final Module winKey = new Module("winkey", "Windows Key Lock", Category.UTILITY,
            "ゲーム中は Windows キーを効かなくする（切り替えキーでオン・オフ）", false);
    public static final BoolSetting winKeyStart = winKey.add(new BoolSetting("start", "起動した時から無効にしておく", true));
    public static final BoolSetting winKeyCombos = winKey.add(new BoolSetting("combos", "Win + ほかのキーのショートカット（Win + Shift + S など）は使えるようにする", true));
    public static final BoolSetting winKeyMsg = winKey.add(new BoolSetting("msg", "切り替えた時にチャットに表示", true));

    // ---- Hotbar scroll limits
    public static final Module hotbar = new Module("hotbarscroll", "Hotbar Scroll Limit", Category.PVP,
            "ホットバーの範囲を制限", false).keywords("Hotbar Scroll");
    public static final SliderSetting hotbarLeft = hotbar.add(new SliderSetting("left", "左端のスロット", 1, 9, 1, 1, ""));
    public static final SliderSetting hotbarRight = hotbar.add(new SliderSetting("right", "右端のスロット", 1, 9, 1, 9, ""));
    public static final BoolSetting hotbarWrap = hotbar.add(new BoolSetting("wrap", "端まで行ったら反対側にループ", false));
    public static final BoolSetting hotbarInvert = hotbar.add(new BoolSetting("invert", "ホイールの向きを逆にする", false));

    // ---- GUI scale beyond vanilla's Large (x3)
    public static final Module guiScale = new Module("guiscale", "GUI Scale", Category.UTILITY,
            "GUIを×4以上にできる", false);
    public static final SliderSetting guiScaleValue = guiScale.add(new SliderSetting("value", "GUIの大きさ", 1, 6, 1, 4, "x"));

    // ---- Zoom (OptiFine / Lunar style)
    public static final Module zoom = new Module("zoom", "Zoom", Category.PVP,
            "キーを押してズーム", true);
    public static final SliderSetting zoomLevel = zoom.add(new SliderSetting("level", "ズーム倍率", 2, 10, 0.5, 4, "x"));
    public static final BoolSetting zoomScroll = zoom.add(new BoolSetting("scroll", "ズーム中にホイールで倍率を変える", true));
    public static final BoolSetting zoomSmooth = zoom.add(new BoolSetting("smooth", "なめらかにズーム", true));
    public static final SliderSetting zoomSpeed = zoom.add(new SliderSetting("speed", "ズームの速さ", 4, 40, 1, 16, ""));
    public static final BoolSetting zoomSens = zoom.add(new BoolSetting("sens", "ズーム中は感度を倍率に合わせて下げる", true));
    public static final BoolSetting zoomCinematic = zoom.add(new BoolSetting("cinematic", "ズーム中はシネマティックカメラ", false));
    public static final BoolSetting zoomToggle = zoom.add(new BoolSetting("toggle", "押すたびにON/OFF（トグル）", false));

    // ---- Snaplook (hold a key to look at yourself / behind you)
    public static final Module snaplook = new Module("snaplook", "Snaplook", Category.PVP,
            "キーを押している間だけ後ろを振り返る（離すと元の視点に戻る。キーは操作設定の FzClient で変更）", true);
    public static final ChoiceSetting snaplookView = snaplook.add(new ChoiceSetting("view", "視点", 0, "前から自分を見る（後ろを振り返る）", "後ろから自分を見る"));
    public static final BoolSetting snaplookToggle = snaplook.add(new BoolSetting("toggle", "押すたびにON/OFF（トグル）", false));

    // ---- Item Position (where the item in your hand sits in first person, and how big it is)
    public static final Module itemPos = new Module("itempos", "ViewModel", Category.PVP,
            "手に持ったアイテムの位置と大きさを変える（一人称）", false).keywords("Item Position", "Item Customizer", "Item Size");
    public static final SliderSetting itemPosX = itemPos.add(new SliderSetting("x", "左右（＋で右）", -0.6, 0.6, 0.02, 0.0, ""));
    public static final SliderSetting itemPosY = itemPos.add(new SliderSetting("y", "上下（＋で上）", -0.6, 0.6, 0.02, 0.0, ""));
    public static final SliderSetting itemPosZ = itemPos.add(new SliderSetting("z", "前後（＋で奥）", -0.5, 1.0, 0.02, 0.0, ""));
    public static final SliderSetting itemPosScale = itemPos.add(new SliderSetting("scale", "大きさ", 30, 150, 5, 100, "%"));

    // ---- 3D skin layers (the outer layer of skins as little cubes)
    public static final Module skinLayers = new Module("skinlayers", "3D Skins", Category.VISUAL,
            "スキンの上のレイヤー（帽子・上着・袖・ズボン）を立体にする", true).keywords("3D Skin Layers");
    public static final BoolSetting skinLayersFlatSemi = skinLayers.add(new BoolSetting("flatsemi", "半透明のところは3Dにしない", true));
    public static final SliderSetting skinLayersHead = skinLayers.add(new SliderSetting("headsize", "頭の立体の大きさ（出っぱり）", 0.25, 2.0, 0.05, 0.4, "px"));
    public static final SliderSetting skinLayersBody = skinLayers.add(new SliderSetting("bodysize", "体・腕・足の立体の大きさ（出っぱり）", 0.25, 2.0, 0.05, 0.35, "px"));
    public static final BoolSetting skinLayersOthers = skinLayers.add(new BoolSetting("others", "ほかのプレイヤーも3Dにする", true));
    public static final SliderSetting skinLayersRange = skinLayers.add(new SliderSetting("range", "3Dにする距離", 4, 64, 4, 24, "m"));
    public static final BoolSetting skinLayersPreview = skinLayers.add(new BoolSetting("preview", "Cosmetics と /pv のプレビューも3Dにする", true));

    // ---- Hitbox
    public static final Module hitbox = new Module("hitbox", "Hitbox", Category.PVP,
            "当たり判定の枠を表示", false);
    public static final BoolSetting hitboxPlayersOnly = hitbox.add(new BoolSetting("playersonly", "プレイヤーだけ表示", true));
    public static final BoolSetting hitboxMargin = hitbox.add(new BoolSetting("margin", "攻撃の判定の余白（0.1）を含める", true));
    /** 0 = the colour below, 1 = the player's team colour (the colour below when they have none). */
    public static final ChoiceSetting hitboxColorMode = hitbox.add(new ChoiceSetting("colormode", "枠の色の決め方", 0, "決めた色", "チームの色"));
    public static final ColorSetting hitboxColor = hitbox.add(new ColorSetting("color", "枠の色", 0xFFFFFFFF));
    public static final SliderSetting hitboxTeamBright = hitbox.add(new SliderSetting("teambright", "チームの色の明るさ", 0.5, 1.5, 0.05, 1.0, "x"));
    public static final SliderSetting hitboxAlpha = hitbox.add(new SliderSetting("alpha", "枠の濃さ", 0.1, 1, 0.05, 0.8, ""));
    public static final SliderSetting hitboxWidth = hitbox.add(new SliderSetting("width", "枠の太さ", 1, 6, 0.5, 2, ""));
    public static final SliderSetting hitboxRange = hitbox.add(new SliderSetting("range", "表示する距離", 8, 64, 4, 32, "m"));
    public static final BoolSetting hitboxSelf = hitbox.add(new BoolSetting("self", "三人称で自分も表示", false));
    public static final BoolSetting hitboxLines = hitbox.add(new BoolSetting("lines", "目の高さと向きの線", false));

    // ---- Cosmetics (other FzClient users see them too). Not in the MODS list: opened from the title screen and
    //      the Right Shift menu (CosmeticsScreen); the settings only live here so they are saved with the rest.
    public static final Module cosmetics = new Module("cosmetics", "Cosmetics", Category.VISUAL,
            "マント・オーラ・ヘイロー。ほかの FzClient ユーザーにも見えます", true).alwaysOn();
    public static final ChoiceSetting cosCape = cosmetics.add(new ChoiceSetting("cape", "マント", 0,
            "なし", "FzClient", "オーロラ", "真夜中の月", "桜と鳥居", "海の底", "噴火", "銀河", "ネオン", "ロイヤル",
            "星降る夜", "黒バラ", "ホタルの森", "雪夜", "流れ星", "スカイランタン", "雷雨", "鯉の池", "ゴースト"));
    public static final ChoiceSetting cosAura = cosmetics.add(new ChoiceSetting("aura", "オーラ", 0, "なし", "ハート", "炎", "魔法", "音符", "雪", "虹", "星", "花びら", "泡", "ソウル",
            "エンダー", "ホタル", "落ち葉", "電撃", "ギャラクシー", "ラブ", "シャドウ", "エメラルド",
            "きらめき", "吹雪", "桜吹雪", "溶岩",
            "エンチャント", "魔法陣", "クリティカル", "経験値", "トーテム", "雨雲", "煙"));
    public static final ChoiceSetting cosHalo = cosmetics.add(new ChoiceSetting("halo", "ヘイロー", 0, "なし", "ゴールド", "虹", "ダーク", "アイス", "サクラ", "星空", "ファイア"));
    public static final ChoiceSetting cosPet = cosmetics.add(new ChoiceSetting("pet", "ペット", 0, "なし", "子犬", "子猫", "ヒヨコ", "子ブタ", "子ヒツジ", "スライム", "ブレイズ", "ガスト", "スノーゴーレム", "クリーパー",
            "ウーパールーパー", "金のウーパー", "青のウーパー", "オウム", "青いオウム",
            "茶色のウーパー", "水色のウーパー", "緑のオウム", "黄色いオウム", "灰色のオウム"));
    /** Every cape (Mojang, OptiFine, FzClient) as soft cloth that waves, see CapeCloth. */
    public static final BoolSetting cosCapeSmooth = cosmetics.add(new BoolSetting("capesmooth", "マントを滑らかに揺らす", true));
    public static final BoolSetting cosOthers = cosmetics.add(new BoolSetting("others", "ほかの FzClient ユーザーのコスメを表示", true));

    // ---- Party detector (waiting lobbies)
    public static final Module partyDetect = new Module("partydetect", "Party Detector", Category.HYPIXEL,
            "待機ロビーで同時に入ってきた人たち（パーティっぽい）をチャットで知らせる", true);
    public static final SliderSetting partyDetectGap = partyDetect.add(new SliderSetting("gap2", "入ってくる時の間隔（これより近いと同時）", 20, 500, 10, 100, "ms"));
    public static final SliderSetting partyDetectQuitGap = partyDetect.add(new SliderSetting("quitgap", "抜ける時の間隔（これより近いと同時）", 20, 1000, 10, 400, "ms"));
    public static final SliderSetting partyDetectMin = partyDetect.add(new SliderSetting("min", "知らせる人数", 2, 4, 1, 2, "人以上"));
    public static final BoolSetting partyDetectSound = partyDetect.add(new BoolSetting("sound", "見つけた時に音を鳴らす", true));

    // ---- Party warp: brings in party members the queue left behind
    public static final Module partyWarp = new Module("partywarp", "Party Warp", Category.HYPIXEL,
            "キューで入れなかったパーティメンバーを、数秒後に /p warp で入れ直す（リーダーの時だけ）", true);
    public static final SliderSetting partyWarpDelay = partyWarp.add(new SliderSetting("delay", "入ってから確認するまでの時間", 1, 6, 0.5, 2.5, "秒"));

    // ---- Requeue: /rq joins the same game again
    public static final Module requeue = new Module("requeue", "Requeue", Category.HYPIXEL,
            "/rq と打つと、同じゲームにもう一度入る（Hypixel）", true);

    // ---- Watchlist: players you picked yourself, announced when they are in your lobby / game (/watch add name)
    public static final Module watchlist = new Module("watchlist", "Watchlist", Category.HYPIXEL,
            "自分で選んだプレイヤーがロビーや試合にいたら知らせる・/watch add 名前 で追加", true);
    public static final BoolSetting watchSound = watchlist.add(new BoolSetting("sound", "見つけた時に音を鳴らす", true));
    public static final SliderSetting watchVolume = watchlist.add(new SliderSetting("volume", "音量", 0.1, 1.0, 0.05, 0.8, ""));
    public static final BoolSetting watchTitle = watchlist.add(new BoolSetting("title", "画面の真ん中に大きく出す", true));
    public static final BoolSetting watchLeave = watchlist.add(new BoolSetting("leave", "いなくなった時もチャットで知らせる", false));
    public static final BoolSetting watchChat = watchlist.add(new BoolSetting("chat", "チャットで発言した時も知らせる（ロビー・パーティ・ギルド・DM）", true));
    public static final BoolSetting watchDenick = watchlist.add(new BoolSetting("denick", "ニックでも、デニックで本名が分かったら知らせる（Stats Overlay のデニックを使う）", true));
    public static final BoolSetting watchTab = watchlist.add(new BoolSetting("tab", "タブの名前の後ろと /pv に [WL] とメモを出す", true));

    // ---- Overlay: player stats in the tab list and chat, /fzstats, tags, denick (id kept as "playerstats" for saved settings)
    public static final Module stats = new Module("playerstats", "Stats Overlay", Category.HYPIXEL,
            "タブとチャットに統計とタグを表示・/pv で詳しい統計・デニック", true).keywords("Overlay", "Hypixel Stats");
    public static final dev.fzkc.fzhud.config.PageSetting statsPageTab = stats.add(new dev.fzkc.fzhud.config.PageSetting("p_tab", "タブリスト"));
    public static final HeaderSetting statsHeadTab = stats.add(new HeaderSetting("h_tab", "表示"));
    public static final BoolSetting statsTab = stats.add(new BoolSetting("tab", "タブに統計を表示（Bed Wars・Duels・TNT Tag・Bow Spleef・Murder Mystery）", true));
    public static final BoolSetting statsTabLobby = stats.add(new BoolSetting("lobby", "ロビーでも統計を表示", false));
    public static final HeaderSetting statsHeadLook = stats.add(new HeaderSetting("h_look", "見た目"));
    /** 0 = like the normal tab list, 1 = shaded (column titles, shaded rows), 2 = clean (column titles, no stripes). */
    public static final ChoiceSetting statsTabStyle = stats.add(new ChoiceSetting("tabstyle", "タブの見た目", 1,
            "いつもの", "影つき（shaded）", "すっきり（clean）"));
    public static final BoolSetting statsRankColors = stats.add(new BoolSetting("rankcolors2", "試合中の名前をランクの色にする（オフ＝チームの色）", false));
    public static final BoolSetting statsTagsInTab = stats.add(new BoolSetting("tabtags", "タブにタグを表示", true));
    /** "again" after opponents of your last game, "party" after your party members (stats/Encounters). */
    public static final BoolSetting statsAgain = stats.add(new BoolSetting("again", "タブに again（前の試合の相手）と party を表示", true));
    public static final BoolSetting statsStar = stats.add(new BoolSetting("star", "Bed Wars：名前の前に星を表示", true));
    public static final dev.fzkc.fzhud.config.PageSetting statsPageCols = stats.add(new dev.fzkc.fzhud.config.PageSetting("p_cols", "タブの列"));
    /** [game][column]: which stat each tab list column shows (0 = none, else index + 1 into Game.stats()). */
    public static final ChoiceSetting[][] statsColumns = statsColumns();

    private static ChoiceSetting[][] statsColumns() {
        dev.fzkc.fzhud.stats.Game[] games = dev.fzkc.fzhud.stats.Game.values();
        ChoiceSetting[][] out = new ChoiceSetting[games.length][];
        for (dev.fzkc.fzhud.stats.Game g : games) {
            dev.fzkc.fzhud.stats.Game.Stat[] all = g.stats();
            String[] options = new String[all.length + 1];
            options[0] = "なし";
            for (int i = 0; i < all.length; i++) options[i + 1] = all[i].label;
            stats.add(new HeaderSetting("h_cols_" + g.key, g.label + " のタブの列（クリックで切り替え・右クリックで戻る）"));
            int[] def = g.defaultColumns();
            out[g.ordinal()] = new ChoiceSetting[dev.fzkc.fzhud.stats.Game.TAB_COLUMNS];
            for (int c = 0; c < dev.fzkc.fzhud.stats.Game.TAB_COLUMNS; c++) {
                int d = c < def.length ? def[c] + 1 : 0;
                out[g.ordinal()][c] = stats.add(new ChoiceSetting("col_" + g.key + "_" + c, "列 " + (c + 1), d, options));
            }
        }
        return out;
    }
    public static final dev.fzkc.fzhud.config.PageSetting statsPageData = stats.add(new dev.fzkc.fzhud.config.PageSetting("p_data", "データ・API"));
    public static final HeaderSetting statsHeadSource = stats.add(new HeaderSetting("h_source", "統計の取得元（使えない時は Bordic）"));
    /** Index into StatsApi.Source: 0 Hypixel API, 1 Bordic, 2 Urchin. Saved number 2 was Bedlify until 2.1.3: read as Bordic, Urchin stays 3. */
    public static final ChoiceSetting statsSource = stats.add(new ChoiceSetting("source", "試合中", 0,
            "Hypixel API（キー必要）", "Bordic", "Urchin（Coral キー）").removed(2, 1));
    public static final ChoiceSetting statsLobbySource = stats.add(new ChoiceSetting("lobbysource", "ロビー（チャット・タブ）", 1,
            "Hypixel API（キー必要）", "Bordic", "Urchin（Coral キー）").removed(2, 1));
    public static final BoolSetting statsBordicFresh = stats.add(new BoolSetting("bordicfresh", "Bordic のデータが30分より古い時は Hypixel API / Urchin のキーで取り直す", true));
    public static final HeaderSetting statsHeadKeys = stats.add(new HeaderSetting("h_keys", "キー（空なら Mellow の設定から自動で読み込み）"));
    public static final TextSetting statsHypixelKey = stats.add(new TextSetting("hypixelkey", "Hypixel API キー", "", 64).secret());
    public static final TextSetting denickAuroraKey = stats.add(new TextSetting("aurorakey", "Aurora API キー（Bed Wars の 過去24時間・7日・30日とデニック）", "", 128).secret());
    public static final HeaderSetting statsHeadWs = stats.add(new HeaderSetting("h_ws", "隠し連勝の推定（Aurora・キー不要）"));
    public static final BoolSetting statsWsEstimate = stats.add(new BoolSetting("wsestimate", "Bed Wars で連勝を隠している人は Aurora の推定を ~12 のように出す（タブ・チャット・/pv）", true));
    public static final SliderSetting statsWsMinStar = stats.add(new SliderSetting("wsminstar", "推定を調べる星の下限（/pv はいつも調べる）", 0, 1000, 10, 100, ""));
    public static final SliderSetting statsWsMinFkdr = stats.add(new SliderSetting("wsminfkdr", "推定を調べる FKDR の下限", 0, 10, 0.5, 1, ""));
    public static final HeaderSetting statsHeadPv = stats.add(new HeaderSetting("h_pv", "/pv コマンド"));
    /** 0 = window, 1 = chat. */
    public static final ChoiceSetting statsPvMode = stats.add(new ChoiceSetting("pvmode", "/pv の表示", 0, "画面", "チャット"));
    public static final HeaderSetting statsHeadData = stats.add(new HeaderSetting("h_data", "記録"));
    public static final BoolSetting statsHistory = stats.add(new BoolSetting("history", "過去24時間・7日・30日の統計のために記録する（この PC だけ）", true));
    public static final dev.fzkc.fzhud.config.PageSetting statsPageChat = stats.add(new dev.fzkc.fzhud.config.PageSetting("p_chat", "チャット"));
    public static final HeaderSetting statsHeadChat = stats.add(new HeaderSetting("h_chat", "チャット"));
    public static final BoolSetting statsChat = stats.add(new BoolSetting("chat", "発言した人の統計をチャットに出す（待機ロビーは全員、ロビーは自分の名前を出した人だけ）", true));
    /** 0 = only in the waiting lobby (none once the game has started), 1 = in games too. */
    public static final ChoiceSetting statsChatWhen = stats.add(new ChoiceSetting("chatwhen", "試合が始まった後の発言", 0, "統計を出さない", "統計を出す"));
    public static final BoolSetting statsChatParty = stats.add(new BoolSetting("chatparty", "パーティチャットの発言には毎回統計を付ける（ロビーでも）", true));
    public static final BoolSetting statsChatInvite = stats.add(new BoolSetting("chatinvite", "パーティに招待してきた人の統計をチャットに出す（Mellow と同じ）", true));
    public static final BoolSetting statsChatStart = stats.add(new BoolSetting("chatstart", "試合が始まったら全員の統計をチャットに出す", true));
    public static final SliderSetting statsChatMinFkdr = stats.add(new SliderSetting("chatminfkdr", "統計を出す FKDR の下限（Bed Wars・0 = 全員・タグ付きの人はいつも出す）", 0, 10, 0.5, 0, ""));
    public static final HeaderSetting statsHeadWarn = stats.add(new HeaderSetting("h_warn", "警告"));
    public static final BoolSetting statsChatWarn = stats.add(new BoolSetting("chatwarn", "タグ付きの人が発言したら警告", true));
    public static final BoolSetting statsChatWarnSound = stats.add(new BoolSetting("chatwarnsound", "警告の時に音を鳴らす", true));
    public static final BoolSetting statsPartyWarn = stats.add(new BoolSetting("partywarn", "パーティにタグ付き・ウォッチリストの人がいたら警告（入った時・入ってきた時・招待された時）", true));
    public static final BoolSetting statsPartyWarnSound = stats.add(new BoolSetting("partywarnsound", "パーティの警告で音を鳴らす", true));
    /** stats/TagAlert: everyone in the waiting lobby and at the start is checked, not only people who talk. */
    public static final HeaderSetting statsHeadTagAlert = stats.add(new HeaderSetting("h_tagalert", "待機中・試合開始のタグ通知"));
    public static final BoolSetting statsTagAlert = stats.add(new BoolSetting("tagalert", "タグ付きの人がいたら音で知らせる（待機中に1人1回と試合開始の一覧、パーティは除く）", true));
    public static final BoolSetting statsTagAlertLine = stats.add(new BoolSetting("tagalertline", "その人とタグをチャットにも出す", true));
    public static final SliderSetting statsTagAlertVolume = stats.add(new SliderSetting("tagalertvolume", "音量", 0.1, 1.0, 0.05, 0.6, ""));
    public static final dev.fzkc.fzhud.config.PageSetting statsPageTags = stats.add(new dev.fzkc.fzhud.config.PageSetting("p_tags", "タグ"));
    public static final HeaderSetting statsHeadIgnore = stats.add(new HeaderSetting("h_tagignore", "/tagignore add 名前 で、その人のタグ通知を出さない（/pv では出る）"));
    public static final HeaderSetting statsHeadWatcher = stats.add(new HeaderSetting("h_watcher", "Watcher"));
    public static final BoolSetting statsWatcher = stats.add(new BoolSetting("watcher", "Watcher のタグを使う", false));
    public static final TextSetting statsWatcherKey = stats.add(new TextSetting("watcherkey", "Watcher API キー", "", 128).secret());
    public static final HeaderSetting statsHeadXadia = stats.add(new HeaderSetting("h_xadia", "Xadia"));
    public static final BoolSetting statsXadia = stats.add(new BoolSetting("xadia", "Xadia のタグを使う", false));
    public static final TextSetting statsXadiaKey = stats.add(new TextSetting("xadiakey", "Xadia API キー", "", 128).secret());
    public static final BoolSetting statsXadiaVerified = stats.add(new BoolSetting("xadiaverified", "Xadia は確認済みのタグだけ", false));
    public static final HeaderSetting statsHeadCoral = stats.add(new HeaderSetting("h_coral", "Coral（Urchin）"));
    public static final BoolSetting statsCoral = stats.add(new BoolSetting("coral", "Coral（Urchin）のタグを使う", false));
    public static final TextSetting statsCoralKey = stats.add(new TextSetting("coralkey", "Coral（Urchin）API キー（タグと Bed Wars の過去24時間・7日・30日）", "", 128).secret());
    public static final dev.fzkc.fzhud.config.PageSetting statsPageDenick = stats.add(new dev.fzkc.fzhud.config.PageSetting("p_denick", "デニック"));
    public static final HeaderSetting denickHead = stats.add(new HeaderSetting("h_denick", "スキンで調べる"));
    public static final BoolSetting denickSkin = stats.add(new BoolSetting("denickskin", "スキンで調べる（キー不要・本人が今そのスキンなら確定）", true));
    public static final HeaderSetting denickHeadNum = stats.add(new HeaderSetting("h_denicknum", "数字で調べる"));
    public static final BoolSetting denickNumbers = stats.add(new BoolSetting("denicknumbers", "Bed Wars のファイナル・ベッドの数字で調べる（Aurora キーが必要）", true));
    public static final SliderSetting denickMinFinals = stats.add(new SliderSetting("denickmin", "数字で調べるファイナル数の下限", 1000, 30000, 500, 15000, ""));
    public static final HeaderSetting denickHeadTeam = stats.add(new HeaderSetting("h_denickteam", "味方を消去法で調べる"));
    public static final BoolSetting denickTeam = stats.add(new BoolSetting("denickteam", "パーティメンバーのうちタブに本名がいない人と、味方のニックを突き合わせる", true));
    public static final BoolSetting denickAskParty = stats.add(new BoolSetting("denickaskparty", "パーティが分からない時は /pl を自動で送る（結果は表示しない）", true));
    public static final HeaderSetting denickHeadShare = stats.add(new HeaderSetting("h_denickshare", "ほかの FzClient ユーザーと共有"));
    public static final BoolSetting denickShare = stats.add(new BoolSetting("denickshare", "見破ったニックを共有する（スキン・数字で見つけた人を送り、ほかの人が見つけた人も表示）", true));
    public static final HeaderSetting denickHeadShow = stats.add(new HeaderSetting("h_denickshow", "表示"));
    public static final BoolSetting denickShowReal = stats.add(new BoolSetting("denickshowreal", "見破ったニックはタブとネームタグで本名にする（後ろにニックを小さく）", true));

    // ---- Levelhead: Bed Wars star / Duels title / Hypixel network level over the nametag on Hypixel (feature/Levelhead;
    // works with the vanilla nametags too). Was a section of Nametags until 2.0.9 (util/Relayout moves saved values).
    public static final Module levelheadMod = new Module("levelhead", "Levelhead", Category.HYPIXEL,
            "名前の上に Bed Wars の星・Duels の称号・Hypixel レベル（Stats Overlay の統計を使う）", true).keywords("LevelHead", "Nametags");
    public static final BoolSetting levelheadSelf = levelheadMod.add(new BoolSetting("self", "自分にも出す（「F5で自分の名前も表示」がオンの時）", false));
    public static final BoolSetting levelheadNetwork = levelheadMod.add(new BoolSetting("net", "何もないときは Hypixel レベルを出す", true));

    // ---- Cheat Detection: the Mellow mod's anticheat checks on every other player while on Hypixel (anticheat/AntiCheat).
    // Was the Overlay's チート検知 page (Config.migrateSplit moves saved values).
    public static final Module cheatDetect = new Module("cheatdetect", "Cheat Detection", Category.HYPIXEL,
            "ほかの人のチートっぽい動きを検知（Mellow と同じ判定）", true);
    public static final HeaderSetting cheatHead = cheatDetect.add(new HeaderSetting("h_cheat", "チート検知 (Mellow と同じ判定でほかの人の動きを見る・Hypixel のどこでも)"));
    public static final BoolSetting cheatOn = cheatDetect.add(new BoolSetting("cheat", "チート検知を使う", true));
    public static final HeaderSetting cheatHeadChecks = cheatDetect.add(new HeaderSetting("h_cheatchecks", "調べるチート"));
    public static final BoolSetting cheatNoSlow = cheatDetect.add(new BoolSetting("cheatns", "NoSlow [NS] (剣でガード・食事・弓を引きながらダッシュ)", true));
    public static final BoolSetting cheatAutoBlock = cheatDetect.add(new BoolSetting("cheatab", "AutoBlock [AB] (ガードしたまま攻撃)", true));
    public static final BoolSetting cheatEagle = cheatDetect.add(new BoolSetting("cheateg", "Eagle [EG] (一瞬しゃがんで立った瞬間にブロックを置く)", true));
    public static final BoolSetting cheatScaffold = cheatDetect.add(new BoolSetting("cheatsc", "Scaffold [SC] (下を見て後ろ向きに速く進みながらブロックを置く)", true));
    /** Violation level at which a player is flagged (Mellow: 10); levels only go up. */
    public static final SliderSetting cheatThreshold = cheatDetect.add(new SliderSetting("cheatthreshold", "VL のしきい値 (ここまで上がったら怪しいと判定)", 1, 100, 1, 10, ""));
    /** Seconds before the same player and check is announced again (while the level keeps going up). */
    public static final SliderSetting cheatCooldown = cheatDetect.add(new SliderSetting("cheatcooldown", "同じ人・同じチートをもう一度知らせるまでの秒数", 0, 60, 1, 5, "秒"));
    public static final HeaderSetting cheatHeadShow = cheatDetect.add(new HeaderSetting("h_cheatshow", "表示"));
    public static final BoolSetting cheatTab = cheatDetect.add(new BoolSetting("cheattab", "タブにチートのタグを表示", true));
    public static final BoolSetting cheatNametag = cheatDetect.add(new BoolSetting("cheatnametag", "ネームタグの上にマークを表示", true));
    public static final BoolSetting cheatChat = cheatDetect.add(new BoolSetting("cheatchat", "チャットで知らせる (/wdr を入れるボタン付き・送信はしない)", true));
    public static final BoolSetting cheatSound = cheatDetect.add(new BoolSetting("cheatsound", "知らせる時に音を鳴らす", false));
    public static final BoolSetting cheatKeep = cheatDetect.add(new BoolSetting("cheatkeep", "ワールドが変わってもタグを残す (ゲームを閉じるまで)", false));

    // ---- Drop protection (only resources and blocks can be dropped)
    public static final Module dropLock = new Module("droplock", "Drop Prevention", Category.PVP,
            "鉄・金・エメラルド・ダイヤ・ブロック以外を捨てないようにする", true).keywords("Drop Protection");
    public static final BoolSetting dropLockBedwars = dropLock.add(new BoolSetting("bedwars", "Bed Wars の時だけ（スコアボードで判定）", true));
    public static final HeaderSetting dropLockHead = dropLock.add(new HeaderSetting("h_allow", "捨ててもいいもの"));
    public static final BoolSetting dropLockIron = dropLock.add(new BoolSetting("iron", "鉄インゴット", true));
    public static final BoolSetting dropLockGold = dropLock.add(new BoolSetting("gold", "金インゴット", true));
    public static final BoolSetting dropLockEmerald = dropLock.add(new BoolSetting("emerald", "エメラルド", true));
    public static final BoolSetting dropLockDiamond = dropLock.add(new BoolSetting("diamond", "ダイヤモンド", true));
    public static final BoolSetting dropLockBlocks = dropLock.add(new BoolSetting("blocks", "ブロック（羊毛・粘土・エンドストーンなど）", true));
    public static final HeaderSetting dropLockHead2 = dropLock.add(new HeaderSetting("h_more", "そのほか"));
    public static final BoolSetting dropLockAlt = dropLock.add(new BoolSetting("alt", "Alt を押している間は何でも捨てられる", true));
    public static final BoolSetting dropLockNotice = dropLock.add(new BoolSetting("notice", "止めた時に画面に知らせる", true));

    // ---- Raw mouse input (Windows)
    public static final Module rawInput = new Module("rawinput", "Raw Input", Category.UTILITY,
            "Windowsのマウス加速を通さず、マウスの生の動きで視点を動かす（Windowsのみ）", false).keywords("Raw Mouse Input");

    // ---- Menu look & layout (id stays "glassui" so saved settings keep working)
    public static final Module glassUi = new Module("glassui", "Appearance", Category.UTILITY,
            "メニューの見た目・色・配置を調整する", true).alwaysOn().keywords("UI");
    /** One choice that sets the style, colours and roundness together; changing a single setting afterwards is fine. */
    public static final ChoiceSetting uiTheme = glassUi.add(new ChoiceSetting("theme", "テーマ", 0,
            "カスタム", "ダーク", "ホワイト", "カジュアル", "ネオン", "サクラ", "オーシャン", "ミッドナイト", "ターミナル", "オーロラ"));
    public static final HeaderSetting uiHeadStyle = glassUi.add(new HeaderSetting("h_style", "スタイル"));
    /**
     * 0 = liquid glass, 1 = classic (dark flat), 2 = neo-brutalism (light: ink outlines, hard shadows; it took the
     * place of the old light "dashboard", so a saved 2 stays light), 3 = terminal (square, scan lines, inverted
     * buttons), 4 = aurora (glowing edges, drifting two-colour gradients). See {@link dev.fzkc.fzhud.gui.Ui}.
     */
    public static final ChoiceSetting uiStyle = glassUi.add(new ChoiceSetting("style", "スタイル", 0,
            "リキッドグラス", "クラシック", "ネオブルータル", "ターミナル", "オーロラ"));
    /** What the liquid glass menus are decorated with: 0 = cherry blossoms and the moon, set into reshaped parts (gui/Yozakura), 1 = nothing. */
    public static final ChoiceSetting uiDecor = glassUi.add(new ChoiceSetting("decor", "リキッドグラスの飾り", 0, "夜桜", "なし"));
    /** The title screen draws its own buttons; this makes them follow the liquid glass style too. */
    public static final BoolSetting uiMenuGlass = glassUi.add(new BoolSetting("menuglass", "タイトル画面もリキッドグラスにする", true));
    /** Off = the game's own screens (multiplayer, options, Esc menu...) follow the style too, see VanillaUi. */
    public static final BoolSetting uiVanillaScreens = glassUi.add(new BoolSetting("vanillascreens", "マルチプレイ・設定・Esc メニューなどをバニラの表示にする", false));
    public static final BoolSetting glassBlur = glassUi.add(new BoolSetting("blur", "ゲーム画面をぼかす", true));
    public static final SliderSetting glassBlurAmount = glassUi.add(new SliderSetting("bluramount", "ぼかしの強さ", 2, 20, 1, 8, ""));
    public static final SliderSetting glassTint = glassUi.add(new SliderSetting("tint", "ガラスの明るさ", 0, 100, 5, 50, "%"));
    public static final SliderSetting uiRadius = glassUi.add(new SliderSetting("radius", "角の丸み", 0, 200, 10, 100, "%"));

    public static final HeaderSetting uiHeadColor = glassUi.add(new HeaderSetting("h_color", "色"));
    public static final ColorSetting uiAccent = glassUi.add(new ColorSetting("accent", "アクセント色", 0xFF5CE1E6));
    public static final ColorSetting uiPanelColor = glassUi.add(new ColorSetting("panelcolor", "パネルの色", 0xFF0C1215));
    public static final SliderSetting uiPanelOpacity = glassUi.add(new SliderSetting("panelopacity", "パネルの濃さ", 20, 100, 5, 100, "%"));
    public static final ColorSetting uiTextColor = glassUi.add(new ColorSetting("textcolor", "文字の色", 0xFFFFFFFF));
    public static final SliderSetting uiBackdrop = glassUi.add(new SliderSetting("backdrop", "後ろの画面の暗さ", 0, 100, 5, 60, "%"));

    public static final HeaderSetting uiHeadLayout = glassUi.add(new HeaderSetting("h_layout", "配置"));
    public static final ChoiceSetting uiPosition = glassUi.add(new ChoiceSetting("position", "メニューの位置", 0, "中央", "左寄せ", "右寄せ"));
    public static final ChoiceSetting uiSidebarSide = glassUi.add(new ChoiceSetting("sidebar", "カテゴリの位置", 0, "左", "右", "上（横並び）"));
    public static final SliderSetting uiSize = glassUi.add(new SliderSetting("size", "メニューの大きさ", 70, 130, 5, 100, "%"));
    public static final ChoiceSetting uiColumns = glassUi.add(new ChoiceSetting("columns", "カードの列数", 0, "自動", "1", "2", "3", "4"));
    public static final SliderSetting uiCardHeight = glassUi.add(new SliderSetting("cardheight", "カードの高さ", 48, 84, 2, 60, ""));
    public static final SliderSetting uiCardGap = glassUi.add(new SliderSetting("cardgap", "カードの間隔", 2, 16, 1, 8, ""));

    public static final HeaderSetting uiHeadLogo = glassUi.add(new HeaderSetting("h_logo", "ロゴ"));
    /** Where the badge + FzClient logo goes in the corner: every screen (also pause menu / inventory), FzClient's menus only, nowhere. */
    public static final ChoiceSetting uiLogoPlace = glassUi.add(new ChoiceSetting("logoplace", "ロゴを出す場所", 0,
            "すべての画面", "FzClient のメニューだけ", "出さない"));
    public static final ColorSetting uiLogoColor = glassUi.add(new ColorSetting("logocolor", "ロゴの色（アイコンと FzClient の文字）", 0xFFFFFFFF));
    public static final SliderSetting uiLogoSize = glassUi.add(new SliderSetting("logosize", "ロゴの大きさ", 50, 200, 10, 100, "%"));

    // ---- Hit Delay Fix (1.8.9 ignores clicks for 10 ticks after a missed swing)
    public static final Module hitDelayFix = new Module("hitdelayfix", "Hitreg", Category.PVP,
            "hitregを良くする", true).alwaysOn();

    // ---- the launcher's keys (overlay, recording): which of Ctrl (1), Shift (2), Alt (4) go with each key.
    //      The keys themselves are Minecraft key bindings (Controls, options.txt); set in the Alt+X overlay.
    public static final Module launcherKeys = new Module("launcherkeys", "Launcher keys", Category.UTILITY,
            "オーバーレイと録画のキーの Ctrl / Shift / Alt", true).alwaysOn();
    private static final String[] KEY_MODS = {"0", "1", "2", "3", "4", "5", "6", "7"};
    public static final ChoiceSetting keyModsOverlay = launcherKeys.add(new ChoiceSetting("overlay", "オーバーレイ", 4, KEY_MODS));
    public static final ChoiceSetting keyModsRecord = launcherKeys.add(new ChoiceSetting("record", "録画", 0, KEY_MODS));
    public static final ChoiceSetting keyModsSave = launcherKeys.add(new ChoiceSetting("save", "直前を保存", 0, KEY_MODS));

    // ---- Block outline
    public static final Module blockOutline = new Module("blockoutline", "Block Overlay", Category.VISUAL,
            "ブロック枠の色・太さ", false).keywords("Block Outline");
    public static final ColorSetting outlineColor = blockOutline.add(new ColorSetting("color", "枠の色", 0xFF5CE1E6));
    public static final SliderSetting outlineAlpha = blockOutline.add(new SliderSetting("alpha", "枠の濃さ", 0.1, 1, 0.05, 0.8, ""));
    public static final SliderSetting outlineWidth = blockOutline.add(new SliderSetting("width", "枠の太さ", 1, 10, 0.5, 2.5, ""));
    public static final BoolSetting outlineFill = blockOutline.add(new BoolSetting("fill", "中を塗りつぶす", false));
    public static final ColorSetting outlineFillColor = blockOutline.add(new ColorSetting("fillcolor", "塗りつぶしの色", 0xFF5CE1E6));
    public static final SliderSetting outlineFillAlpha = blockOutline.add(new SliderSetting("fillalpha", "塗りつぶしの濃さ", 0.05, 0.8, 0.05, 0.2, ""));
    public static final BoolSetting outlineThrough = blockOutline.add(new BoolSetting("through", "壁越しにも枠を見せる", false));

    // ---- Low Fire: the fire and pumpkin overlays (id "overlays": it also held Hurt Cam until 2.0.9)
    public static final Module overlays = new Module("overlays", "Low Fire", Category.VISUAL,
            "炎を低く・消す、カボチャの視界を消す", true).keywords("Hurt Cam / Low Fire", "Pumpkin", "Overlay");
    public static final ChoiceSetting fireMode = overlays.add(new ChoiceSetting("fire", "炎の表示", 1, "そのまま", "低くする", "消す"));
    public static final BoolSetting hidePumpkin = overlays.add(new BoolSetting("pumpkin", "カボチャをかぶった時の視界のフタを消す", false));
    public static final SliderSetting fireHeight = overlays.add(new SliderSetting("fireheight", "炎を下げる量", 0.05, 0.5, 0.05, 0.3, ""));

    // ---- Hurt Cam: the screen tilt and the FOV kick when you get hit (was part of "overlays"; util/Relayout moves saved values)
    public static final Module hurtCamMod = new Module("hurtcam", "Hurt Cam", Category.PVP,
            "被ダメ時の画面の揺れと FOV", true);
    public static final SliderSetting hurtCam = hurtCamMod.add(new SliderSetting("hurtcam", "ダメージ時の画面の揺れ", 0, 1, 0.05, 0.0, "x"));
    public static final SliderSetting kbFov = hurtCamMod.add(new SliderSetting("kbfov", "被弾時のFOV（＋広げる/－狭める/0オフ）", -30, 30, 1, 10, "°"));
    public static final SliderSetting kbFovTime = hurtCamMod.add(new SliderSetting("kbfovtime", "広げている時間", 0.2, 1.5, 0.05, 0.5, "秒"));

    // ---- Height Limit (learned per game and map from "Build height limit reached!")
    public static final Module heightLimit = new Module("heightlimit", "Height Limit", Category.HYPIXEL,
            "高さ上限までのブロック数を表示（一度上限に当たるとマップごとに覚える）", true);
    public static final BoolSetting heightLimitText = heightLimit.add(new BoolSetting("text", "照準の下に「上限まで」を表示", true));
    public static final BoolSetting heightLimitAlways = heightLimit.add(new BoolSetting("always", "遠くてもいつも表示", false));
    public static final BoolSetting heightLimitPlane = heightLimit.add(new BoolSetting("plane", "近づいたら上限の高さに面を表示", true));
    public static final SliderSetting heightLimitWarn = heightLimit.add(new SliderSetting("warn", "表示し始める距離", 1, 30, 1, 8, " ブロック"));
    public static final ColorSetting heightLimitColor = heightLimit.add(new ColorSetting("color", "面の色", 0xFFFF5555));
    public static final BoolSetting heightLimitShare = heightLimit.add(new BoolSetting("share", "高さ上限をほかの FzClient ユーザーと共有する（行ったことのないマップもわかる）", true));

    // ---- Hypixel: hides Hypixel's own clutter (boss bar ads, AFK title, lobby lines), see HypixelCleanup; tidy join and
    // countdown lines, see HypixelLines
    public static final Module hypixel = new Module("hypixel", "Hypixel Cleanup", Category.HYPIXEL,
            "Hypixel のじゃまな表示を消して、入った・出た・カウントダウンを見やすくする", true).keywords("Hypixel", "Hypixel Mods");
    public static final HeaderSetting hypHeadLines = hypixel.add(new HeaderSetting("h_lines", "チャットの表示を整理"));
    public static final BoolSetting hypLineJoins = hypixel.add(new BoolSetting("linejoins", "入った・出たの表示を整理（+ (05/16) 名前）", true));
    public static final BoolSetting hypLinePad = hypixel.add(new BoolSetting("linepad", "人数の桁をそろえる（5/16 → 05/16）", true));
    public static final BoolSetting hypFoldJoins = hypixel.add(new BoolSetting("foldjoins", "入った・出たを1行にまとめる（最後の人だけ）", false));
    public static final BoolSetting hypLineCount = hypixel.add(new BoolSetting("linecount", "カウントダウンの表示を整理", true));
    public static final BoolSetting hypFoldCount = hypixel.add(new BoolSetting("foldcount", "カウントダウンを1行にまとめる", true));
    public static final HeaderSetting hypHeadHide = hypixel.add(new HeaderSetting("h_hide", "消すもの"));
    public static final BoolSetting hypBossbar = hypixel.add(new BoolSetting("bossbar", "上のボスバー（広告）を消す", true));
    public static final BoolSetting hypAfk = hypixel.add(new BoolSetting("afk", "AFK のタイトルを消す", true));
    public static final BoolSetting hypAfkChat = hypixel.add(new BoolSetting("afkchat", "AFK のチャットも消す", true));
    public static final BoolSetting hypJoins = hypixel.add(new BoolSetting("joins", "ロビーの「〇〇 joined the lobby!」を消す", true));
    public static final BoolSetting hypBoxes = hypixel.add(new BoolSetting("boxes", "ほかの人がミステリーボックスを見つけた通知を消す", true));
    public static final BoolSetting hypWatchdog = hypixel.add(new BoolSetting("watchdog", "Watchdog の BAN 数のお知らせを消す", false));
    public static final BoolSetting hypRewards = hypixel.add(new BoolSetting("rewards", "試合中の「+25 coins!」などの報酬メッセージを消す", false));

    // ---- Billiards (FzClient users play together in Hypixel lobbies; paused by itself in games)
    public static final Module billiards = new Module("billiards", "Billiards", Category.HYPIXEL,
            "FzClient同士でロビーでビリヤード（ゲーム中は自動で一時停止）", true);
    public static final BoolSetting billiardsInvites = billiards.add(new BoolSetting("invites", "招待を受け取る", true));
    public static final ChoiceSetting billiardsCpuLevel = billiards.add(new ChoiceSetting("cpulevel", "CPUの強さ", 1, "弱い", "普通", "強い"));
    public static final BoolSetting billiardsCpuBody = billiards.add(new BoolSetting("cpubody", "CPUの姿を表示", true));
    public static final BoolSetting billiardsSounds = billiards.add(new BoolSetting("sounds", "効果音", true));
    public static final BoolSetting billiardsAimShare = billiards.add(new BoolSetting("aimshare", "狙いを相手に表示", true));

    /** Billiards is on (it still only runs in lobbies: see BilliardGate). */
    public static boolean billiardsEnabled() { return billiards.enabled; }

    // ---- Auto GG (Hypixel): gg at the end of every game with an end summary (Bed Wars, Duels, Sky Wars...) and gl at
    // the pregame countdown "The game starts in 5 seconds!". Auto GL was a module of its own until 2.0.9 (util/Relayout).
    public static final Module autoGG = new Module("autogg", "Auto GG", Category.HYPIXEL,
            "試合終了で gg・開始のカウントダウンで gl を自動で送る", false).keywords("Auto GL");
    public static final HeaderSetting autoGGHead = autoGG.add(new HeaderSetting("h_gg", "試合終了（Auto GG）"));
    public static final BoolSetting autoGGOn = autoGG.add(new BoolSetting("gg", "試合終了で送る（Auto GG）", true));
    public static final TextSetting autoGGText = autoGG.add(new TextSetting("text", "送る言葉", "gg", 40));
    public static final SliderSetting autoGGDelay = autoGG.add(new SliderSetting("delay", "送るまでの時間", 0, 5, 0.05, 1, "秒"));
    public static final BoolSetting autoGG2 = autoGG.add(new BoolSetting("second", "2つ目も送る", false));
    public static final TextSetting autoGGText2 = autoGG.add(new TextSetting("text2", "2つ目の言葉", "gg wp", 40));
    public static final SliderSetting autoGGDelay2 = autoGG.add(new SliderSetting("delay2", "1つ目から2つ目までの時間", 0, 5, 0.05, 0.5, "秒"));
    public static final BoolSetting autoGGHypixelOnly = autoGG.add(new BoolSetting("hypixel", "Hypixelでだけ動かす", true));
    public static final HeaderSetting autoGLHead = autoGG.add(new HeaderSetting("h_gl", "試合開始（Auto GL）"));
    public static final BoolSetting autoGLOn = autoGG.add(new BoolSetting("gl", "試合開始で送る（Auto GL）", false));
    static { autoGG.keywordFor("Auto GL", autoGLOn); }
    public static final TextSetting autoGLText = autoGG.add(new TextSetting("gltext", "送る言葉", "gl", 40));
    public static final SliderSetting autoGLAt = autoGG.add(new SliderSetting("glat", "カウントダウンの残り何秒で送る", 1, 5, 1, 5, "秒"));
    public static final SliderSetting autoGLDelay = autoGG.add(new SliderSetting("gldelay", "送るまでの時間", 0, 5, 0.05, 0.5, "秒"));
    public static final BoolSetting autoGLHypixelOnly = autoGG.add(new BoolSetting("glhypixel", "Hypixelでだけ動かす", true));

    /** Auto GG's two halves: the module and that half's own switch. */
    public static boolean autoGGEnabled() { return autoGG.enabled && autoGGOn.get(); }
    public static boolean autoGLEnabled() { return autoGG.enabled && autoGLOn.get(); }

    // ---- Party Callout (Bed Wars: at the start, one party chat line naming the one team to go for; uses the
    // Overlay's game start list, its stats and tags)
    public static final Module partyCallout = new Module("partycallout", "Party Callout", Category.HYPIXEL,
            "Bed Wars の試合開始時に、狙うべきチームを1つだけパーティチャットに送る（パーティの時だけ・Stats Overlay の統計を使う）", false);
    public static final HeaderSetting pcHeadLevel = partyCallout.add(new HeaderSetting("h_level", "強さの基準（FKDR・自分のチームは見ない）"));
    public static final SliderSetting pcSweat = partyCallout.add(new SliderSetting("sweat", "sweat と言う FKDR（チームの誰か1人がこれ以上）", 2, 15, 0.5, 5, ""));
    public static final SliderSetting pcWatch = partyCallout.add(new SliderSetting("watch", "チーム名だけ言う FKDR（誰か1人がこれ以上）", 1, 10, 0.5, 2, ""));
    public static final SliderSetting pcFree = partyCallout.add(new SliderSetting("free", "敵が全員この FKDR 以下なら Free", 0, 5, 0.25, 1, ""));
    public static final BoolSetting pcTags = partyCallout.add(new BoolSetting("tags", "タグ付き・ウォッチリストの人がいるチームを一番に言う（/tagignore の人は除く）", true));
    public static final HeaderSetting pcHeadText = partyCallout.add(new HeaderSetting("h_text", "送る文（{team} = チーム名・空なら送らない）"));
    public static final TextSetting pcCheatText = partyCallout.add(new TextSetting("cheattext", "タグ付きがいるチーム", "{team} is cheating", 60));
    public static final TextSetting pcSweatText = partyCallout.add(new TextSetting("sweattext", "sweat のチーム", "{team} is sweat", 60));
    public static final TextSetting pcWatchText = partyCallout.add(new TextSetting("watchtext", "チーム名だけの時", "{team}", 60));
    public static final TextSetting pcFreeText = partyCallout.add(new TextSetting("freetext", "全員弱い時", "Free", 60));
    public static final SliderSetting pcDelay = partyCallout.add(new SliderSetting("delay", "送るまでの時間", 0, 5, 0.05, 0.5, "秒"));

    // ---- Performance (id "optimize"): Optimization, Performance and Unfocused FPS were three modules until 2.0.9 and
    //      are one now (util/Relayout moves saved values; FastStart still reads optimize.enabled / faststart from the file).
    //      Page 1 keeps the picture exactly as before (Patcher-style things OptiFine and FzClientOpt don't touch, so all
    //      three work together), page 2 draws less (looks a little different), page 3 caps the FPS.
    public static final Module optimize = new Module("optimize", "Performance", Category.UTILITY,
            "FPS を上げる（見た目そのままの軽量化・描く量を減らす・FPS 上限）", true)
            .keywords("Optimization", "Optimize", "Unfocused FPS", "FPS Boost", "FPS");
    public static final dev.fzkc.fzhud.config.PageSetting optPageLight = optimize.add(new dev.fzkc.fzhud.config.PageSetting("p_light", "見た目そのまま"));
    public static final BoolSetting optHolograms = optimize.add(new BoolSetting("holograms", "ホログラム（浮いている文字）を軽く描く", true));
    public static final BoolSetting optGlErrors = optimize.add(new BoolSetting("glerrors", "GL エラーの確認を省く（毎フレームの待ちが減る）", true));
    /** NVIDIA + shader pack: no waiting for the driver thread at every entity (feature/DriverWait). */
    public static final BoolSetting optDriverWait = optimize.add(new BoolSetting("driverwait", "シェーダー使用中のドライバーの待ちをなくす（NVIDIA・戻すには再起動）", true));
    public static final BoolSetting optFont = optimize.add(new BoolSetting("font", "文字の描画を使い回す（同じ文字を毎フレーム作り直さない）", true));
    public static final BoolSetting optSoundQueue = optimize.add(new BoolSetting("soundqueue", "音の読み込みでゲームを止めない（初めて鳴る音で固まらない）", true));
    public static final BoolSetting optLight = optimize.add(new BoolSetting("light", "明るさの計算を速くする（結果は同じ）", true));
    public static final BoolSetting optWarm = optimize.add(new BoolSetting("warm", "よく使う部品をタイトル画面で先に読み込む（初めて使うときに止まらない）", true));
    public static final BoolSetting optFontPages = optimize.add(new BoolSetting("fontpages", "文字や大きな画像を先に用意する（初めて出るときに止まらない）", true));
    public static final BoolSetting optChunkGrid = optimize.add(new BoolSetting("chunkgrid", "ワールドを移動したときの準備を速くする", true));
    public static final BoolSetting optSky = optimize.add(new BoolSetting("sky", "空の色を毎フレーム計算し直さない（Forge の不具合を直す）", true));
    /** Item model vertices kept after the first time (ItemCache): the same picture, fewer vertices sent each frame. */
    public static final BoolSetting optItemCache = optimize.add(new BoolSetting("itemcache", "アイテムの描画をキャッシュ（戦闘中の FPS アップ）", true));
    /** Needed before the settings are loaded: FastStart reads it straight from the file. */
    public static final BoolSetting optFastStart = optimize.add(new BoolSetting("faststart", "起動を速くする（Forge の二重の読み込みを省く・次の起動から）", true));
    public static final HeaderSetting optHeadLimits = optimize.add(new HeaderSetting("h_limits", "上限（下げると見た目が変わる）"));
    public static final SliderSetting optTileDist = optimize.add(new SliderSetting("tiledist", "チェスト・看板・頭などの描画距離（64 = いつも通り）", 8, 64, 4, 64, "m"));
    public static final SliderSetting optParticles = optimize.add(new SliderSetting("maxparticles", "パーティクルの上限（4000 = いつも通り）", 200, 4000, 200, 4000, ""));
    public static final BoolSetting optNoParticles = optimize.add(new BoolSetting("noparticles", "パーティクルを完全に消す", false));
    public static final BoolSetting optNoGlint = optimize.add(new BoolSetting("noglint", "エンチャントの光沢を描かない", false));

    // draw less of what is far away or hidden (the old Performance module: its ON/OFF is "reduce" now)
    public static final dev.fzkc.fzhud.config.PageSetting optPageReduce = optimize.add(new dev.fzkc.fzhud.config.PageSetting("p_reduce", "描く量を減らす"));
    public static final BoolSetting perfReduce = optimize.add(new BoolSetting("reduce", "遠く・壁の向こうを描かずに軽くする（見え方が少し変わる）", false));
    public static final SliderSetting perfItems = optimize.add(new SliderSetting("items", "アイテム・経験値の描画距離", 4, 32, 2, 12, "m"));
    public static final SliderSetting perfMobs = optimize.add(new SliderSetting("mobs", "モブ・アーマースタンドの描画距離", 8, 64, 4, 32, "m"));
    public static final SliderSetting perfFrames = optimize.add(new SliderSetting("frames", "額縁・絵画の描画距離", 4, 64, 4, 24, "m"));
    public static final SliderSetting perfLobbyPlayers = optimize.add(new SliderSetting("lobbyplayers", "ロビーで描くプレイヤーの数（近い順・100 = 全員）", 0, 100, 5, 30, "人"));
    public static final BoolSetting perfCull = optimize.add(new BoolSetting("cull", "壁の向こうのモブ・アイテムを描かない", false));
    public static final BoolSetting perfNoWeather = optimize.add(new BoolSetting("noweather", "雨・雪を描かない", false));
    public static final BoolSetting perfNoClouds = optimize.add(new BoolSetting("noclouds", "雲を描かない", false));
    public static final BoolSetting perfNoAnim = optimize.add(new BoolSetting("noanim", "水・溶岩・炎などのテクスチャのアニメーションを止める", false));

    // FPS caps (the old Unfocused FPS module: its ON/OFF is "bgfps" now)
    public static final dev.fzkc.fzhud.config.PageSetting optPageFps = optimize.add(new dev.fzkc.fzhud.config.PageSetting("p_fps", "FPS 上限"));
    /** Title screen / menus without a world: Minecraft itself caps these at 30 FPS. Always applies (even with Performance off). */
    public static final SliderSetting perfTitleFps = optimize.add(new SliderSetting("titlefps", "タイトル画面のFPS上限（常に有効・260で無制限）", 30, 260, 10, 120, " FPS"));
    public static final SliderSetting perfMenuFps = optimize.add(new SliderSetting("menufps", "メニュー中のFPS上限（240で無制限）", 15, 240, 5, 240, " FPS"));
    public static final BoolSetting optBgFps = optimize.add(new BoolSetting("bgfps", "ウィンドウが非アクティブの時は FPS を下げる", true));
    static { optimize.keywordFor("Unfocused FPS", optBgFps); }
    public static final SliderSetting optBgLimit = optimize.add(new SliderSetting("bglimit", "その間のFPS上限", 5, 60, 5, 15, " FPS"));
    /** Hitch recorder (util/HitchWatch): where the game was when a frame took long, written to the log. */
    public static final BoolSetting optHitchLog = optimize.add(new BoolSetting("hitchlog", "カクつきの原因をログに記録する（調査用・軽い）", true));
    public static final SliderSetting optHitchMs = optimize.add(new SliderSetting("hitchms", "記録するカクつきの長さ（これ以上）", 50, 500, 10, 100, " ms"));

    /** Performance's "draw less" page is on (the module and its own switch). */
    public static boolean reduceOn() { return optimize.enabled && perfReduce.get(); }
    /** The unfocused-window FPS cap is on. */
    public static boolean bgFpsOn() { return optimize.enabled && optBgFps.get(); }

    // ---- Bug fixes in the style of Patcher
    public static final Module fixes = new Module("fixes", "Bug Fixes", Category.UTILITY,
            "1.8.9 のバグを直す", true);
    public static final BoolSetting fixInventory = fixes.add(new BoolSetting("inventory", "ポーション効果中にインベントリが右にずれるのを直す", true));
    public static final BoolSetting fixMouseDelay = fixes.add(new BoolSetting("mousedelay", "マウスの遅れを直す（狙った所にちゃんと当たる）", true));
    public static final BoolSetting fixResourcePack = fixes.add(new BoolSetting("resourcepack", "サーバーのリソースパックを使った攻撃を防ぐ", true));
    public static final BoolSetting fixHotbarMouse = fixes.add(new BoolSetting("hotbarmouse", "インベントリでマウスボタンのホットバーキーでも入れ替えできるようにする", true));
    public static final BoolSetting fixSideButtons = fixes.add(new BoolSetting("sidebuttons", "マウスのサイドボタン（Button 4 / 5）がクリックや Shift と同時押しでも正しく反応するようにする", true));
    /** MixinNetHandlerPlayClient: Hypixel removes scoreboards the client never had; vanilla throws and logs each one. */
    public static final BoolSetting fixScoreboard = fixes.add(new BoolSetting("scoreboard", "ワールド移動時のスコアボードのエラーでログがあふれるのを防ぐ", true));

    // ---- Branding (window title, icon, loading logo, main menu)
    public static final Module branding = new Module("branding", "Branding", Category.UTILITY,
            "名前・アイコン・タイトル画面", true).keywords("FzClient Branding");
    public static final TextSetting brandTitle = branding.add(new TextSetting("title", "ウィンドウの名前", "FzClient 1.8.9", 60));
    public static final BoolSetting brandSplash = branding.add(new BoolSetting("splash", "起動ロゴと色をFzClientに（次回起動）", true));
    public static final BoolSetting brandIcon = branding.add(new BoolSetting("icon", "ウィンドウアイコンを変える（次回起動）", true));
    public static final BoolSetting brandCustomMenu = branding.add(new BoolSetting("custommenu", "オリジナルのタイトル画面（動く背景）", true));
    public static final BoolSetting brandMenuTitle = branding.add(new BoolSetting("menutitle", "バニラ画面の題字をFzClientに", true));
    public static final ColorSetting brandMenuColor = branding.add(new ColorSetting("menucolor", "バニラのタイトル画面の文字の色", 0xFF5CE1E6));
    public static final BoolSetting brandLine = branding.add(new BoolSetting("brandline", "タイトル画面にバージョンを表示", true));
    // the logo next to names (FzUsers): its own section, last (saved by key, so the new order changes nothing saved)
    public static final HeaderSetting fzUsersHead = branding.add(new HeaderSetting("h_users", "FzClient ユーザーのロゴ"));
    public static final BoolSetting fzUsersShowMe = branding.add(new BoolSetting("showme", "自分が FzClient を使っていることをほかの FzClient ユーザーに見せる", true));
    public static final BoolSetting fzUsersOthers = branding.add(new BoolSetting("others", "ほかの FzClient ユーザーの名前の横にもロゴを出す", true));

    // ---- Reconnect
    public static final Module reconnect = new Module("reconnect", "Reconnect", Category.SERVER,
            "切断時の再接続ボタン", true);
    public static final BoolSetting reconnectAuto = reconnect.add(new BoolSetting("auto", "自動で再接続する", false));
    public static final SliderSetting reconnectDelay = reconnect.add(new SliderSetting("delay", "自動再接続までの秒数", 1, 30, 1, 5, "秒"));

    // ---- Screenshot helper
    public static final Module screenshot = new Module("screenshot", "Screenshot", Category.UTILITY,
            "スクショを保存＆コピー", true).keywords("Screenshot Helper");
    public static final BoolSetting screenshotCopy = screenshot.add(new BoolSetting("copy", "クリップボードにコピーする", true));
    public static final BoolSetting screenshotAsync = screenshot.add(new BoolSetting("async", "裏で保存して、撮る瞬間のカクつきをなくす", true));
    public static final BoolSetting screenshotPreview = screenshot.add(new BoolSetting("preview", "撮ったスクショのプレビューを出す", true));
    public static final SliderSetting screenshotPreviewTime = screenshot.add(new SliderSetting("previewtime", "プレビューを出す秒数", 2, 15, 1, 5, "秒"));

    // ---- Low HP warning
    public static final Module lowHp = new Module("lowhp", "Low HP Warning", Category.PVP,
            "低体力で画面が赤くなる", false);
    public static final SliderSetting lowHpHearts = lowHp.add(new SliderSetting("hearts", "ハートがいくつ以下で出すか", 1, 10, 0.5, 4, "個"));
    public static final BoolSetting lowHpPulse = lowHp.add(new BoolSetting("pulse", "ドクドク点滅させる", true));

    // ---- Hit particles
    public static final Module particles = new Module("particles", "Particles", Category.PVP,
            "殴った時の粒子を増やす", false);
    public static final SliderSetting particleMult = particles.add(new SliderSetting("multiplier", "量", 1, 5, 1, 2, "x"));
    public static final BoolSetting particleSharp = particles.add(new BoolSetting("sharp", "毎回ダメージ増加（青い）パーティクル", true));
    public static final BoolSetting particleCrit = particles.add(new BoolSetting("crit", "毎回クリティカルのパーティクル", false));

    // ---- Death coordinates
    public static final Module deathCoords = new Module("deathcoords", "Death Coordinates", Category.UTILITY,
            "死亡座標をチャットに表示", true).keywords("Death Info");

    // ---- Name Hider (your own name is drawn as another name, on your screen only)
    public static final Module nameHider = new Module("namehider", "Nick Hider", Category.UTILITY,
            "自分の名前を画面の上だけ別の名前にする（録画・スクショ用）", false).keywords("Name Hider");
    public static final TextSetting nameHiderName = nameHider.add(new TextSetting("name", "表示する名前", "You", 16));
    public static final TextSetting nameHiderExtra = nameHider.add(new TextSetting("extra", "ほかにも隠す名前（ニックなど・カンマ区切り）", "", 80).secret());
    public static final BoolSetting nameHiderSkin = nameHider.add(new BoolSetting("skin", "自分のスキンもデフォルト（Steve）にする", false));

    // ---- Discord Rich Presence
    public static final Module discord = new Module("discord", "Discord RPC", Category.UTILITY,
            "Discordにプレイ中表示", true).keywords("Discord Rich Presence");
    public static final BoolSetting discordServer = discord.add(new BoolSetting("server", "サーバーのアドレスを表示", true));
    public static final BoolSetting discordMode = discord.add(new BoolSetting("mode", "スコアボードの題名（BED WARSなど）を表示", true));

    // ---- Chat: how chat looks, shortcuts, history and typing. Translation, alerts, recruit pickup and the Discord
    // relay used to be pages of this module and are modules of their own now (Config.migrateSplit moves saved values).
    public static final Module chat = new Module("chat", "Chat", Category.CHAT,
            "チャットの表示・略語・履歴・入力", true);

    public static final dev.fzkc.fzhud.config.PageSetting chatPage_look = chat.add(new dev.fzkc.fzhud.config.PageSetting("p_look", "表示"));
    public static final HeaderSetting chatHead1 = chat.add(new HeaderSetting("h_smooth", "なめらか表示"));
    public static final BoolSetting smoothChatOn = chat.add(new BoolSetting("smooth", "新しいチャットを下からスッと出す", true));
    public static final SliderSetting chatSpeed = chat.add(new SliderSetting("smoothspeed", "その速さ", 2, 40, 1, 14, ""));

    public static final HeaderSetting chatHead2 = chat.add(new HeaderSetting("h_tweaks", "表示・操作"));
    public static final BoolSetting chatTimestamps = chat.add(new BoolSetting("timestamps", "時刻を表示 [12:34]", false));
    public static final BoolSetting chatSeconds = chat.add(new BoolSetting("seconds", "時刻に秒も付ける", false));
    public static final BoolSetting chatCompact = chat.add(new BoolSetting("compact", "同じメッセージが続いたら1行にまとめる (x2)", true));
    public static final BoolSetting chatCopy = chat.add(new BoolSetting("copy", "Ctrl+クリックでメッセージをコピー", true));

    public static final dev.fzkc.fzhud.config.PageSetting chatPage_style = chat.add(new dev.fzkc.fzhud.config.PageSetting("p_style", "見た目"));
    public static final HeaderSetting chatHeadLook = chat.add(new HeaderSetting("h_look", "見た目・タブ・チャットヘッド"));
    public static final BoolSetting chatCustom = chat.add(new BoolSetting("custom", "FzClient のチャット表示を使う（OFF = いつもの表示）", true));
    public static final BoolSetting chatTabs = chat.add(new BoolSetting("tabs", "チャットを開いた時にタブを出す（すべて / パーティ / ギルド / 個人）", true));
    public static final BoolSetting chatTabSend = chat.add(new BoolSetting("tabsend", "タブで送り先も変える（パーティ = /pc、ギルド = /gc、個人 = /r）", true));
    public static final BoolSetting chatHeads = chat.add(new BoolSetting("heads", "発言の左にスキンの顔を出す", true));
    public static final ColorSetting chatBgColor = chat.add(new ColorSetting("bgcolor", "背景の色", 0xFF000000));
    public static final SliderSetting chatBgOpacity = chat.add(new SliderSetting("bgopacity", "背景の濃さ", 0, 100, 5, 50, "%"));
    public static final ChoiceSetting chatBgStyle = chat.add(new ChoiceSetting("bgstyle", "背景の形", 0, "行ごと", "まとめて1枚"));
    public static final SliderSetting chatRadius = chat.add(new SliderSetting("radius", "角の丸み（まとめて1枚の時）", 0, 8, 1, 3, ""));
    public static final SliderSetting chatLineHeight = chat.add(new SliderSetting("lineheight", "行の高さ", 9, 14, 1, 9, ""));
    public static final BoolSetting chatShadow = chat.add(new BoolSetting("shadow", "文字に影を付ける", true));

    public static final HeaderSetting chatHeadSize = chat.add(new HeaderSetting("h_size", "大きさ"));
    public static final BoolSetting chatSize = chat.add(new BoolSetting("size", "チャットの大きさをここで決める（OFF = 設定 → チャット設定 の値）", false));
    public static final SliderSetting chatScale = chat.add(new SliderSetting("scale", "文字の大きさ", 30, 150, 5, 100, "%"));
    public static final SliderSetting chatWidth = chat.add(new SliderSetting("width", "幅", 40, 480, 10, 320, "px"));
    public static final SliderSetting chatHeightOpen = chat.add(new SliderSetting("heightopen", "高さ（開いている時）", 20, 360, 10, 180, "px"));
    public static final SliderSetting chatHeightClosed = chat.add(new SliderSetting("heightclosed", "高さ（閉じている時）", 20, 360, 10, 90, "px"));

    public static final dev.fzkc.fzhud.config.PageSetting chatPage_short = chat.add(new dev.fzkc.fzhud.config.PageSetting("p_short", "略語"));
    public static final HeaderSetting chatHeadShort = chat.add(new HeaderSetting("h_short", "ショートカット（「略語=送る文」で書く。略語だけ打って Enter で置き換え）"));
    public static final BoolSetting chatShortcutsOn = chat.add(new BoolSetting("shortcuts", "ショートカットを使う", true));
    public static final TextSetting[] chatShortcuts = {
            chat.add(new TextSetting("short1", "ショートカット 1", "gg=Good game!", 120)),
            chat.add(new TextSetting("short2", "ショートカット 2", "gl=Good luck, have fun!", 120)),
            chat.add(new TextSetting("short3", "ショートカット 3", "", 120)),
            chat.add(new TextSetting("short4", "ショートカット 4", "", 120)),
            chat.add(new TextSetting("short5", "ショートカット 5", "", 120)),
            chat.add(new TextSetting("short6", "ショートカット 6", "", 120)),
    };

    public static final dev.fzkc.fzhud.config.PageSetting chatPage_history = chat.add(new dev.fzkc.fzhud.config.PageSetting("p_history", "履歴"));
    public static final HeaderSetting chatHead4 = chat.add(new HeaderSetting("h_history", "履歴（/fzhistory でコマンド履歴、/chatlog でログ）"));
    public static final BoolSetting historyOn = chat.add(new BoolSetting("history", "チャットとコマンドの履歴を残す", true));
    public static final BoolSetting historyKeep = chat.add(new BoolSetting("keep", "メニューやサーバー移動でチャットを消さない", true));
    public static final BoolSetting historySent = chat.add(new BoolSetting("sent", "送信履歴（↑キー）を次回に引き継ぐ", true));
    public static final SliderSetting historyScroll = chat.add(new SliderSetting("scrollback", "さかのぼれるチャットの行数（ゲーム中ずっと）", 500, 20000, 500, 10000, "行"));
    public static final BoolSetting historyLog = chat.add(new BoolSetting("log", "チャットを日付別ファイルに保存", true));

    public static final dev.fzkc.fzhud.config.PageSetting chatPage_input = chat.add(new dev.fzkc.fzhud.config.PageSetting("p_input", "入力"));
    public static final HeaderSetting chatHead5 = chat.add(new HeaderSetting("h_ime", "日本語入力"));
    public static final BoolSetting imeOn = chat.add(new BoolSetting("ime", "チャットで日本語（IME）を打てるようにする", true));
    public static final ChoiceSetting imeMode = chat.add(new ChoiceSetting("imemode", "入力のしかた", 0, "チャットに直接打つ", "別ウィンドウの入力欄"));
    public static final BoolSetting imeCommandAscii = chat.add(new BoolSetting("cmdascii", "「/」でチャットを開いた時は英数入力にする", true));
    public static final BoolSetting imeAuto = chat.add(new BoolSetting("imeauto", "[別窓] チャットを開いたら入力欄を出す", true));
    public static final BoolSetting imeSendDirect = chat.add(new BoolSetting("imesend", "[別窓] Enterで直接送信（OFFは入力のみ）", true));

    public static final HeaderSetting chatHeadCmd = chat.add(new HeaderSetting("h_cmd", "コマンド候補"));
    public static final BoolSetting cmdSuggestOn = chat.add(new BoolSetting("cmdsuggest", "コマンドの候補を出す（Tab決定・↑↓選択）", true));
    public static final BoolSetting cmdHypixel = chat.add(new BoolSetting("cmdhypixel", "Hypixelの主なコマンドも候補に入れる", true));
    public static final SliderSetting cmdRows = chat.add(new SliderSetting("cmdrows", "候補の最大数", 3, 12, 1, 8, "個"));

    // ---- Translate: foreign chat translation and romaji to Japanese (were Chat's 翻訳 page and romaji settings)
    public static final Module translate = new Module("translate", "Translate", Category.CHAT,
            "外国語チャットの翻訳と、ローマ字を日本語に変換", true);
    public static final dev.fzkc.fzhud.config.PageSetting chatPage_tr = translate.add(new dev.fzkc.fzhud.config.PageSetting("p_tr", "翻訳"));
    public static final HeaderSetting chatHead3 = translate.add(new HeaderSetting("h_translate", "翻訳（/tr en こんにちは で翻訳して送信）"));
    public static final BoolSetting translatorOn = translate.add(new BoolSetting("translate", "外国語のチャットを翻訳する", false));
    public static final ChoiceSetting trMode = translate.add(new ChoiceSetting("trmode", "翻訳のしかた", 0, "[訳] ボタンを押した時だけ", "自動で翻訳して下に表示"));
    public static final ChoiceSetting trScope = translate.add(new ChoiceSetting("trscope", "対象", 0, "プレイヤーのチャットだけ", "すべてのメッセージ"));
    public static final ChoiceSetting trTarget = translate.add(new ChoiceSetting("trtarget", "翻訳先の言語", 0, Translator.LANG_NAMES));
    public static final ChoiceSetting trSendLang = translate.add(new ChoiceSetting("trsendlang", "/tr で送る時の言語（省略時）", 1, Translator.LANG_NAMES));
    public static final ChoiceSetting trProvider = translate.add(new ChoiceSetting("trprovider", "翻訳サービス", 0, "Google（キー不要）", "DeepL（APIキーが必要）"));
    public static final TextSetting trDeeplKey = translate.add(new TextSetting("deeplkey", "DeepLのAPIキー", "", 80).secret());

    public static final dev.fzkc.fzhud.config.PageSetting chatPage_romaji = translate.add(new dev.fzkc.fzhud.config.PageSetting("p_romaji", "ローマ字変換"));
    public static final HeaderSetting chatHeadRomaji = translate.add(new HeaderSetting("h_romaji", "ローマ字変換"));
    public static final BoolSetting romajiOn = translate.add(new BoolSetting("romaji", "ローマ字を日本語にして送る（arigatou → ありがとう）", true));
    public static final BoolSetting romajiIncoming = translate.add(new BoolSetting("romajiin", "ほかの人のローマ字を日本語で表示（こんにちは(konnitiha)）", true));
    public static final BoolSetting romajiKanji = translate.add(new BoolSetting("romajikanji", "漢字にも変換する（Googleの日本語変換を使う）", true));
    public static final BoolSetting romajiAscii = translate.add(new BoolSetting("romajiascii", "チャットを開いたら英数入力にする（ローマ字変換用・半角/全角でIMEに切替）", false));
    // The list itself is edited with /jdict or in Notepad: settings text fields have no IME, so Japanese could only be pasted there
    public static final HeaderSetting chatHeadRomajiDict = translate.add(new HeaderSetting("h_romajidict", "ローマ字の辞書（/jdict add kusa 草 で追加・/jdict keep sore で変換しない・/jdict open でメモ帳で編集）"));
    public static final BoolSetting romajiDict = translate.add(new BoolSetting("romajidict", "辞書の言葉はそのまま使う（漢字変換にも送らない）", true));

    // ---- Chat Alerts: sounds, invite popups, Bed Wars void alerts (were Chat's 通知 and Bed Wars pages)
    public static final Module chatAlerts = new Module("chatalerts", "Chat Alerts", Category.CHAT,
            "通知音・招待のポップアップ・Bed Wars の落下通知", true);
    public static final dev.fzkc.fzhud.config.PageSetting chatPage_sound = chatAlerts.add(new dev.fzkc.fzhud.config.PageSetting("p_sound", "通知音"));
    public static final HeaderSetting chatHeadSound = chatAlerts.add(new HeaderSetting("h_sound", "通知音"));
    public static final BoolSetting chatPartySound = chatAlerts.add(new BoolSetting("partysound", "パーティチャットで音を鳴らす", true));
    public static final BoolSetting chatMentionSound = chatAlerts.add(new BoolSetting("mentionsound", "自分の名前が呼ばれたら音を鳴らす", true));
    public static final TextSetting chatMentionWords = chatAlerts.add(new TextSetting("mentionwords", "名前以外に反応する言葉（, 区切り）", "", 80));
    public static final BoolSetting chatMentionMark = chatAlerts.add(new BoolSetting("mentionmark", "呼ばれたメッセージの頭に @ を付ける", true));
    public static final ChoiceSetting chatSoundType = chatAlerts.add(new ChoiceSetting("soundtype", "音の種類", 0, "ピコン", "ポロン（経験値）", "ハープ"));
    public static final SliderSetting chatSoundVolume = chatAlerts.add(new SliderSetting("soundvolume", "音量", 0.1, 1.0, 0.05, 0.7, ""));
    public static final BoolSetting chatInviteSound = chatAlerts.add(new BoolSetting("invitesound", "パーティ招待・フレンド申請が来たら音を鳴らす", true));
    public static final dev.fzkc.fzhud.config.PageSetting chatPage_popup = chatAlerts.add(new dev.fzkc.fzhud.config.PageSetting("p_popup", "ポップアップ"));
    public static final HeaderSetting chatHeadPopup = chatAlerts.add(new HeaderSetting("h_popup", "招待のポップアップ（Y か N で答える）"));
    public static final BoolSetting chatPopupParty = chatAlerts.add(new BoolSetting("popupparty", "パーティ招待をポップアップで出す", true));
    public static final BoolSetting chatPopupFriend = chatAlerts.add(new BoolSetting("popupfriend", "フレンド申請をポップアップで出す", true));
    public static final ChoiceSetting chatPopupPos = chatAlerts.add(new ChoiceSetting("popuppos", "場所", 0, "上の真ん中", "右上", "左上"));
    public static final SliderSetting chatPopupTime = chatAlerts.add(new SliderSetting("popuptime", "出しておく時間", 5, 60, 1, 15, "秒"));
    public static final dev.fzkc.fzhud.config.PageSetting chatPage_bw = chatAlerts.add(new dev.fzkc.fzhud.config.PageSetting("p_bw", "Bed Wars"));
    public static final HeaderSetting bwHeadVoid = chatAlerts.add(new HeaderSetting("h_void", "void（奈落）に落ちた時"));
    /** 0 = off, 1 = everyone, 2 = teammates, 3 = enemies. */
    public static final ChoiceSetting bwVoidSound = chatAlerts.add(new ChoiceSetting("voidsound", "落ちた時に音を鳴らす", 1, "オフ", "全員", "味方だけ", "敵だけ"));
    public static final BoolSetting bwVoidParty = chatAlerts.add(new BoolSetting("voidparty", "味方が落ちたらパーティチャットに送る", false));
    public static final TextSetting bwVoidText = chatAlerts.add(new TextSetting("voidtext", "送る文（{name} = 落ちた人の名前）", "{name} fell into the void!", 80));
    public static final BoolSetting bwVoidPartySelf = chatAlerts.add(new BoolSetting("voidpartyself", "自分が落ちた時も送る", false));

    /** Party recruit pickup (RecruitPickup): a lobby post like "bw 4s 2/4" gets the poster's name sent in all chat. */
    public static final Module recruit = new Module("recruit", "Recruit Pickup", Category.HYPIXEL,
            "ロビーで「2/4」みたいな募集をした人の名前を自動で送る", true);
    public static final HeaderSetting recruitHead = recruit.add(new HeaderSetting("h_recruit", "Hypixel のロビーで「2/4」みたいな募集をした人の名前を全体チャットに自動で送る"));
    public static final BoolSetting recruitOn = recruit.add(new BoolSetting("recruit", "募集拾いを使う（切り替えキーは 操作設定 → FzClient）", false));
    public static final BoolSetting recruit2 = recruit.add(new BoolSetting("recruit2", "○/2 の募集を拾う", false));
    public static final BoolSetting recruit3 = recruit.add(new BoolSetting("recruit3", "○/3 の募集を拾う", false));
    public static final BoolSetting recruit4 = recruit.add(new BoolSetting("recruit4", "○/4 の募集を拾う", false));
    public static final TextSetting recruitWords = recruit.add(new TextSetting("recruitwords", "キーワード（空 = 全部・, 区切りでどれか1つを含む募集だけ）", "", 60));
    public static final TextSetting recruitExclude = recruit.add(new TextSetting("recruitexclude", "除外ワード（, 区切り・どれか1つでも入っていたら拾わない）", "", 60));
    public static final HeaderSetting recruitHeadStats = recruit.add(new HeaderSetting("h_recruitstats", "募集した人の Bed Wars の成績で絞る（0 = 絞らない）"));
    public static final SliderSetting recruitMinStar = recruit.add(new SliderSetting("recruitminstar", "星がこれ以上", 0, 1000, 10, 0, "✫"));
    public static final SliderSetting recruitMaxStar = recruit.add(new SliderSetting("recruitmaxstar", "星がこれ以下", 0, 1000, 10, 0, "✫"));
    public static final SliderSetting recruitMinFkdr = recruit.add(new SliderSetting("recruitminfkdr", "FKDR がこれ以上", 0, 20, 0.5, 0, ""));
    public static final SliderSetting recruitMaxFkdr = recruit.add(new SliderSetting("recruitmaxfkdr", "FKDR がこれ以下", 0, 20, 0.5, 0, ""));
    public static final SliderSetting recruitMinWlr = recruit.add(new SliderSetting("recruitminwlr", "WLR がこれ以上", 0, 10, 0.5, 0, ""));
    public static final BoolSetting recruitUnknown = recruit.add(new BoolSetting("recruitunknown", "成績がわからない人（ニックなど）も拾う", false));
    public static final HeaderSetting recruitHeadSend = recruit.add(new HeaderSetting("h_recruitsend", "送り方"));
    public static final SliderSetting recruitDelay = recruit.add(new SliderSetting("recruitdelay", "拾うまでの待ち時間", 0, 10, 0.5, 0, "秒"));
    public static final SliderSetting recruitWait = recruit.add(new SliderSetting("recruitwait", "同じ人には何分あける", 1, 30, 1, 5, "分"));
    public static final BoolSetting recruitNotice = recruit.add(new BoolSetting("recruitnotice", "送った時にチャットで知らせる", true));

    // ---- Discord Relay: party chat to a Discord webhook (was Chat's 転送 page). Personal: never in share codes.
    public static final Module relay = new Module("relay", "Discord Relay", Category.CHAT,
            "パーティチャットを Discord の Webhook に転送", true);
    public static final HeaderSetting chatHeadRelay = relay.add(new HeaderSetting("h_relay", "Discordへ転送（/fzrelay test でテスト）"));
    public static final BoolSetting relayOn = relay.add(new BoolSetting("relay", "パーティチャットを送る", false));
    public static final TextSetting relayUrl = relay.add(new TextSetting("relayurl", "Webhook URL（人に見せない）", "", 200).secret());
    public static final BoolSetting relaySelf = relay.add(new BoolSetting("relayself", "自分の発言も送る", true));

    /** Each chat feature is on when its module and its own switch are both on. */
    public static boolean smoothChatEnabled() { return chat.enabled && smoothChatOn.get(); }
    public static boolean chatTweaksEnabled() { return chat.enabled; }
    public static boolean translatorEnabled() { return translate.enabled && translatorOn.get(); }
    public static boolean chatHistoryEnabled() { return chat.enabled && historyOn.get(); }
    public static boolean imeEnabled() { return chat.enabled && imeOn.get(); }
    public static boolean commandSuggestEnabled() { return chat.enabled && cmdSuggestOn.get(); }
    public static boolean partyRelayEnabled() { return relay.enabled && relayOn.get(); }
    public static boolean recruitEnabled() { return recruit.enabled && recruitOn.get(); }

    // ---- Language
    public static final Module language = new Module("language", "Language", Category.UTILITY,
            "表示言語を切り替え", true).alwaysOn();
    public static final ChoiceSetting langChoice = language.add(new ChoiceSetting("lang", "言語 / Language", 0, "日本語", "English"));

    // ---- Theme (chroma speed etc.)
    public static final Module theme = new Module("theme", "Chroma", Category.VISUAL,
            "クロマ（虹色）の流れる速さ", true).alwaysOn();
    public static final SliderSetting chromaSpeed = theme.add(new SliderSetting("speed", "1周にかかる秒数", 0.5, 10, 0.5, 3, "秒"));

    // ---- Menu click sound
    public static final Module menuSound = new Module("menusound", "Menu Sound", Category.UTILITY,
            "メニューのクリック音", true);
    public static final ChoiceSetting menuSoundType = menuSound.add(new ChoiceSetting("type", "音の種類", 0, "ボタン", "ポコッ", "ピコン", "カチッ", "決定"));
    public static final BoolSetting menuSoundCancel = menuSound.add(new BoolSetting("cancel", "キャンセル音（戻る・閉じる・OFFにする時）", true));
    public static final SliderSetting menuSoundPitch = menuSound.add(new SliderSetting("pitch", "音の高さ", 0.5, 2.0, 0.05, 1.0, "x"));

    /**
     * Modules that belong to the client itself (look, window, language ...). The menu lists them under
     * "クライアント設定" instead of their own category. Add an id here to move another module there.
     */
    public static final List<String> CLIENT_SETTINGS = Arrays.asList(
            "branding", "theme", "borderless", "rawinput", "screenshot", "guiscale", "menusound", "language", "glassui");

    public static boolean isClientSetting(Module m) {
        return CLIENT_SETTINGS.contains(m.id);
    }

    private static Module clientPage;

    /**
     * One page with every client setting: each client module's name (with its switch) followed by its settings.
     * The settings are the modules' own objects, so changes here are the same as on their own pages. Not saved
     * as a module of its own.
     */
    public static Module clientPage() {
        if (clientPage == null) {
            Module page = new Module("clientsettings", "Client Settings", Category.UTILITY, "クライアント全体の設定", true).alwaysOn();
            // most used first: the look of the menus, language, then the rest
            String[] order = {"glassui", "language", "theme", "menusound", "branding", "borderless", "rawinput", "guiscale", "screenshot"};
            List<String> ids = new ArrayList<String>(Arrays.asList(order));
            for (String id : CLIENT_SETTINGS) if (!ids.contains(id)) ids.add(id);
            for (String id : ids) {
                for (Module m : FEATURES) {
                    if (!m.id.equals(id) || hiddenInMenu(m)) continue;
                    page.add(new dev.fzkc.fzhud.config.ModuleHeaderSetting(m));
                    for (dev.fzkc.fzhud.config.Setting st : m.settings) page.add(st);
                }
            }
            clientPage = page;
        }
        return clientPage;
    }

    /** Always on and nothing to set (or not available on this system), so the menus don't list it. */
    public static boolean hiddenInMenu(Module m) {
        // Windows only (Win32 window / raw mouse): not shown on a Mac. Discord works on a Mac too (DiscordIpc).
        if (!dev.fzkc.fzhud.util.Os.WIN && (m == borderless || m == rawInput)) return true;
        if (m == discord && !dev.fzkc.fzhud.integration.DiscordIpc.supported()) return true;
        return m == hitDelayFix || m == cosmetics || m == launcherKeys;
    }

    public static final List<Module> FEATURES = new ArrayList<Module>(Arrays.asList(
            sprint, fullbright, tnt, animations, itemPhysics, nametags, saturation, debugScreen, motionBlur, guiScale, borderless, winKey, noLoading, timeChanger, colorGrade, hotbar, zoom, snaplook, itemPos, rawInput, dropLock, partyDetect, partyWarp, requeue, hypixel, billiards, watchlist, stats, levelheadMod, cheatDetect, recruit, cosmetics, skinLayers, hitbox, hitDelayFix, blockOutline, launcherKeys, overlays, hurtCamMod, heightLimit, autoGG, partyCallout, optimize, fixes, chat, translate, chatAlerts, relay, discord, reconnect, screenshot, lowHp, particles, deathCoords, nameHider, branding, menuSound, language, glassUi, theme));

}
