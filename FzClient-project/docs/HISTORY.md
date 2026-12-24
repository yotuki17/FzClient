# これまでの作業記録

会話の中で作った・直したことを、分野ごとにまとめたものです。

## MOD（FzClient 本体）

### メニュー・UI
- 「Liquid Glass UI」を「UI」に改名。見た目を3種類から選べる：リキッドグラス / クラシック / ダッシュボード。
- カテゴリの位置を 左 / 右 / 上（横並び）から選べる。アクセント色・角丸なども変更可。
- 「Client Settings」はカテゴリ一覧から分けて、上の細いボタンにした。押すと全部まとめた1ページが開く。
- 画面の隅のロゴ（全 GUI 共通）の場所・文字色・鳥の色・大きさを設定できる。
- ダッシュボード表示：色付きタイル、有効率のドーナツ、「最近の変更」一覧（config/fzclient-recent.json）。
- タッチ音は実際にボタンに当たったときだけ鳴る。
- 「Serever」の誤字修正、English ボタンの枠ずれ修正。
- バージョンは mcmod.info から読む（gradle.properties だけ変えれば良い）。

### タイトル画面
- オリジナルのタイトル画面。左にお気に入りサーバー、右に **FzClient** と **Cosmetics** のカード。
- 大きいボタン（Singleplayer / Multiplayer）の下は Options と Mods の2つ。
- 左下のアカウントを押すと切り替え画面（Microsoft のデバイスコードログイン、オフライン、Windows の暗号化で保存）。
- タイトル画面の FPS 上限（初期 120）。

### Game menu（Esc）
- 「FzClient Settings / Cosmetics」の段を追加。並び：Back to Game → Achievements/Statistics → Open to LAN → FzClient Settings/Cosmetics → Options/Mod Options → Disconnect。
- 右シフトの FzClient メニューは元の「MODS / Edit HUD」の2枚のまま。

### チャット（Chatting 風）
- タブ：All / Party / Guild / DMs。決まった形の行だけ振り分ける（`Party > ...`、`Guild|Officer > ...`、`From|To ...`）。
- タブで送信先も変わる：Party → /pc、Guild → /gc、DMs → /r。
- チャットヘッド、背景色・透明度・形・角丸、行の高さ、文字の影、ショートカット（例 gg=Good game!）。
- コマンド候補：スペースの後にサブコマンド（説明付き）と名前（フレンド・ギルド・パーティ・DM・タブの人）を表示。名前はチャットから覚える（config/fzclient-names.json）。

### Bed Wars 向け
- Drop Protection：鉄・金・エメラルド・ダイヤ・ブロック以外を捨てない（Bed Wars のみ、Alt で解除）。
- Party Detector：待機ロビーで同時に入ってきた人数から「2Qパーティの可能性」を知らせる。抜けも同じ人数で減らす。HUD に「パーティ: 2Q ×1」/「FREE」。
  - 入る間隔 100ms、抜ける間隔 400ms。自分が入った直後 2 秒は無視。
  - ソロ・デュエル（スコアボードの Mode やロビー定員 2）では表示しない。上限 4Q（モードが分かればチーム人数まで）。

### HUD・見た目
- Fullbright に「暗視の効果」モード（影 MOD でも効く）。
- クロスヘア：一人称以外では消す。透明のプレイヤーに合わせても色を変えない。
- ターゲット HUD：実際にダメージが入ったときだけ（NPC は出ない）。弓が当たったときも出る。
- Ping：Hypixel はタブの ping をほぼ更新しないので、5 秒ごとにサーバーへ自分で ping を測る（PingMeter）。
- Discord のステータスの下に「Website」ボタン。

### FzClient ユーザー同士
- FzClient を使っている人のネームタグとタブに鳥のマーク（サーバーに UUID と最終時刻だけ保存）。

### コスメティック
- マント：FzClient / オーロラ / ミッドナイト / サクラ / 自作。オーラ：ハート・炎・魔法・音符・雪・虹（ドット絵、影 MOD でも見える自前描画）。
- 翼と頭のアクセは作ったが、要望で削除。
- 自作マントは `config/fzclient-cape.png`。どんな画像でも自動でマントの形にする（2:1 はそのまま、46×22 は OptiFine 形式として変換、それ以外は背中に切り抜いて貼る）。
- サーバー経由でほかの FzClient ユーザーにも見える。保存のときは Mojang の本人確認（session join）を通す。透明のプレイヤーには描かない。
- 開く場所：タイトル画面の右のカード、Game menu のボタン。左にキャラのプレビュー（ドラッグで回転）。

### モジュール一覧の整理（2.0.9）
- Optimization・Performance・Unfocused FPS を 1 つの「Performance」に（id は optimize のまま）。ページは「見た目そのまま」「描く量を減らす」「FPS 上限」。昔の Performance の ON/OFF は「描く量を減らす」、Unfocused FPS の ON/OFF は「ウィンドウが非アクティブの時は FPS を下げる」になった。
- Auto GL は Auto GG にまとめた（gg と gl それぞれにスイッチ）。
- 分けたもの：Hurt Cam（Low Fire から）、Levelhead（Nametags から）、Speedometer（Clock から）。
- 名前を Lunar / Feather / Badlion に合わせた：Custom F3、No Loading Screen、Borderless Fullscreen、Hotbar Scroll Limit、ViewModel、3D Skins、Stats Overlay、Drop Prevention、Raw Input（Client Settings へ移動）、Appearance、Block Overlay、Low Fire、Hypixel Cleanup、Branding、Screenshot、Nick Hider、Discord RPC、Direction HUD、Lobby Parties、Watchlist HUD、Sprint Status、Memory Usage。検索は昔の名前でも見つかる（Module.keywords）。
- 保存した設定と共有コードは util/Relayout が新しい場所へ移す（config の version 4、新しいコードには fmt:layout2 の印）。2.0.8 で新しい設定を読むと、消えたモジュールと新しいモジュールの値は初期値に戻る。

### ロビーのカクつきとネームタグ（2.0.9）
- 3D Skins のメッシュの作り置きが 48 人分しかなく、人の多いロビーで作り直しが続いて 50〜60 ms のフレームが出ていた。192 人分にして、作るのは 1 フレーム 2 人まで、60 秒描かれなかったものは捨てる。
- util/HitchWatch：長く止まったフレームの原因（呼び出し元、GC、ワールド移動）を `FzClient-Hitch` としてログに書く。Performance の「FPS 上限」ページで切り替え。
- Denick のスキン記録の保存は別スレッド。
- Nametags に「見た目」（最新版 / カスタム）。最新版は 1.21.2 以降の描き方：壁越しの文字が 50 %、四角い 25 % の背景、大きさ 0.025。色や丸みを変えていた設定と共有コードはカスタムのまま（util/Relayout.nametagStyle）。
- カスタムスカイは削除。
- 開発用テスト：hitchwatch、lobbyhitch（`-Dfzclient.lhvar=props` で額縁・看板・頭・チェスト）、nametaglook。

### 飾りの多いロビーとシェーダー（2.1.0）
- シェーダー使用中、OptiFine はエンティティを 1 体描くたびに glGetError を呼ぶ。NVIDIA のドライバーは別スレッドで動くので、そのたびに待ちが入り、1500 体でフレームの約 8 割がこの待ちだった。feature/DriverWait が GL_DEBUG_OUTPUT と GL_DEBUG_OUTPUT_SYNCHRONOUS をオンにして、ドライバーをゲームのスレッドで動かす。ゲームを閉じるまで戻らない。シェーダーなしではエンティティ 1000 体以上で逆に遅くなるので、シェーダーパックを使った時だけ。
- feature/ItemFilter：アイテムを 1 個描くたびに全ブロックのテクスチャのフィルターを 2 回書き換えていたのを、サンプラーの付け外しに変えた。エンチャント付き、内蔵モデル、OptiFine のマルチテクスチャ（AF / AA）では使わない。
- 開発用テスト：decor（防具立て 1500 体を頭・ブロック・手持ち・文字で計測、`-Dfzclient.driverwait=off|always`）。

### シェーダー中のネームタグ（2.1.1）
- エンティティの描画中はシェーダーパックのプログラムが動いているので、テクスチャなしの背景は最後に使ったテクスチャの色になり、文字も暗くなる。feature/WorldLabels が Nametags・Levelhead・チートの印を記録だけしておき、パックの最後の処理のあと（HUD の前）に、同じ行列・同じ霧で描く。OptiFine の深度テクスチャ（読むだけ）を画面の深度に写すので、壁や手に持ったアイテムには隠れる。
- 残っている違い：燃えている時やブロックに埋まっている時は、名前が炎やブロックの手前に出る。バニラの名前とホログラムは対象外。
- パーティの判定（タブの party / again、タグの警告音）は、ニックの本名がわかっていれば本名でも比べる。
- 軽量化（シェーダー中）：ItemCache の頂点を VBO に置く、ワールドの文字をディスプレイリストにする、頭の持ち主を 1 回だけ読む。飾り 1500 体で手持ち 84 → 199 fps、文字 68 → 104 fps。

### 募集の絞り込みと、止まる瞬間の軽量化（2.1.2）
- Recruit Pickup：募集した人の Bed Wars の星・FKDR・WLR で絞れる（ChatStats で調べる。8 秒で届かなければ「わからない人」の扱い）。
- util/FontPages：日本語などの文字の画像（unicode_page）を裏で先に読んでおく。初めて出るときの止まりが約 24 ms から約 3 ms。
- util/BigPictures：同じスイッチ。リソースパックの大きな画像（持ち物・チェストの画面、絵画など、13 万画素以上）を裏で読み、1 tick に 1 MB ずつグラボへ送って TextureManager に入れておく。2560x2560 の絵画は、初めて見えた瞬間に約 0.2 秒止まっていた。まだ誰も描いていない画像は、リソースパックの読み込み直しの直前に外す（ゲームが読み直して長くなるのを防ぐ）。
- util/ChunkGrid：ワールドが変わるたびに作るチャンクの入れ物（描画距離 16 で 17424 個 × 4 層）の名前を、1 個ずつではなくまとめて OpenGL に頼む。いつも同じ行列は 1 回だけ聞く。シェーダーなしで 96 → 12 ms（本物のゲームのログでは 0.15〜0.3 秒止まっていた）。
- util/FrameStats：CPU 使用率は別のスレッドで聞く。Windows の返事が 0.47 秒かかって、ゲームが止まった記録があった。
- cosmetic/AnimatedCapes：動くマントの画像は別のスレッドで読む（コスメ画面を開いたときに 0.15 秒止まっていた）。読んでいる間は、ほかのマントを代わりに出さない。
- util/HitchWatch：カクつきの記録に、その瞬間に読んだ画像の数・時間・一番長かったものを書く（mixin/MixinTextureManager）。
- util/SoundQueue：音のライブラリは、初めて鳴る音のファイルを読む間ずっとロックを持っていて、ゲームは毎フレーム 2 回そのロックを待つ（最長 13 ms）。命令をロックのいらない列に入れ、ファイルはロックの外で読む。読めないファイルは無音に、途中で切れたファイルはそこまで鳴らす（ライブラリは永久ループになる）。
- util/LightCheck：明るさの計算（World.checkLightFor、Chunk の再チェックなど）を同じ手順・同じ結果のまま、チャンクの配列で直接行う。約 4 倍速い。ほかの MOD が同じ場所を変えているとき（FeatherOpt、Dynamic Lights など。boot/FzMixinPlugin が調べる）は何もしない。
- util/ClassWarmup：前回使ったクラスの名前を config/fzclient-classes.txt に残し、次の起動のタイトル画面で先に読み込む（実行はしない）。
- util/EntityNames：頭の上の名前の部品を毎フレーム作り直さない。飾り 1500 体の文字で 89 → 124 fps（1440p・BSL）。
- util/FontCache：OptiFine の「光る部分」（emissive）があるリソースパックで、看板の文字が消える不具合を修正。2 回目の描画では文字の使い回しをしない（2.1.1 以前からあった）。
- feature/ItemCache：シェーダーなしでも頂点を VBO に置く。シェーダーなしの戦闘で 485 → 688 fps。まれに 255 段階で 1 だけ違う点が出る。
- ランチャー：Java のメモリ掃除の設定を `_JAVA_OPTIONS` で渡す（コマンドラインが変わると Discord が手動で追加したゲームを忘れるため）。1 回の停止が約 8 ms から 2〜3 ms。プレイヤーが Java の引数で決めたものと、それと対になるものは変えない（ConcGCThreads、InitialTenuringThreshold があると Java が起動しなくなる）。
- util/FileJobs：設定・覚えた名前・高さ制限・ニックのスキン・ウォッチリスト・タグの除外リストのファイルは、裏の 1 本のスレッドが順番に読み書きする。書く前に新しい版が来たら新しい方だけを書く。終了するときは最大 5 秒待つ。ファイルの入れ替えは 1 段階（ATOMIC_MOVE）で行い、ウイルス対策ソフトなどが開いているときは最大 0.6 秒くり返す（前は先に古いファイルを消していて、そのとき失敗すると記録がなくなることがあった）。
- stats/History：成績の記録ファイルを書いている間（1500 人分で約 0.13 秒）もロックを持たない。読むのはタイトル画面の裏で。終了するときは、残っている記録を待ってから書く。
- cosmetic/SkinLayers3D：立体スキンは、ダウンロードした画像がメモリに残っていればそれから作る（グラボから読み戻すと、描き終わるまで待つ）。1 フレームの 2 人目は、1 人目が 1 ms 以内で終わったときだけ。
- integration/MediaSession・SpotifyTimeline・feature/WinKeyLock：補助のプログラムは別のスレッドで起動する。起動中に押した音楽のキーは取っておき、起動したら送る。
- billiards：CPU は台のコピーを使って別のスレッドで考える（1 回で最長 0.1 秒ほど止まっていた）。
- cosmetic/PetFx・MobTextures：ペットは初めて描くときに 1 匹ずつ作り、画像は起動中に裏で読む。
- feature/AsyncScreenshot：写真はグラボに頼んでおき、届いてから受け取る（PBO と glFenceSync。使えない環境では今までどおり）。書き出しに失敗したときも、グラボのバッファを返す。
- 見た目の修正（どれも 2.1.1 以前からあった）：
  - cosmetic/SkinLayers3D：ダウンロード中のスキンは平らなまま描き、届いてから立体にする。前は標準スキンの形で作ってしまい、その人の帽子や上着が出ないままになることがあった。リソースパックを変えたときも作り直す。
  - feature/Performance：観戦中は、透明な防具立ての体をゲームと同じように薄く描く。壁の向こうを描かない機能は、名前が出ているものを隠さない。1 ブロックより大きいモブは 8 つの角も調べる。
  - util/FontCache：使い回した文字のあとにも、最後の色コードの色が残る（2 行に分けた文字の 2 行目）。OptiFine の Custom Colors を切り替えたら作り直す。太字などで終わる文は、影の太字が本体の最初にも残る（ゲームのクセ）ので、始まりの状態ごとに分けて覚える。前は、同じ文を影なしで描くと太字に見えることがあった。
  - feature/Nametags・Levelhead：持ち物画面の自分の上には名前を出さない。
- 開発用テスト：recruitstats、fontpages、bigpictures、chunkgrid、soundqueue、lightcheck、names、itemshader、glowsign、coslook、waits、lookfix。`-Dfzclient.spikes=5.5` で遅いフレームの原因を書く（util/SpikeTrace）。

### チャットの「OpenGL Error: 1281」（2.1.3）
- util/TerrainGuard：OptiFine の Render Regions がオンのとき、地形のかたまり（RenderChunk）の多くが 1 つの大きなバッファを分け合う。そこでグラボが断る頼みごとが 2 種類あり、OptiFine がチャットに「OpenGL Error: 1281 (Invalid value)」と出していた。ランチャーの OptiFine のおすすめ設定（1.0.10〜）が Render Regions をオンにするので、それを使った人に出る。設定はそのままで、どちらも OptiFine に渡る前にゲーム側のクラスで止める。見た目は同じ。OptiFine のクラスには触らない。
  - ワールドを移動した直後：前のワールドの地形が遅れて出来上がり、もう消したバッファに書こうとしていた（場所が足りないと新しいバッファまで作り、誰も消さなかった）。捨てた RenderChunk（deleteGlResources）のデータは受け取らない（mixin/MixinRenderChunk・MixinVertexBuffer）。
  - 「木：スマート」（ofTrees:4）で、中の葉がお互いを全部隠しているかたまり：「葉の層あり」の印だけが付いて頂点は 0 個、置き場所は -1。見えている間は毎フレーム断られていた。最後に受け取ったデータが空で、自分のバッファを持たないもの（glBufferId < 0）は描かない（mixin/MixinVboRenderList）。
  - 描くかどうかは VboRenderList の @Redirect で聞く。1 フレームに何千回も通る所なので、通るたびに CallbackInfo を作る @Inject を VertexBuffer.drawArrays に入れるのはやめた（JIT が消してくれるとは限らない）。priority 500：同じ所を書き換えるほかの MOD がいたら、そちらを優先する。
- 開発用テスト：terrainguard（葉を詰めた石の箱で再現する。直しを外すと失敗することを確認済み）。

### 起動中やリソースパックの読み込みでゲームごと落ちる（2.1.4）
- util/SoundStart：1.8.9 に付いている LWJGL 2.9 のバグをよける（Windows は 2.9.4、Mac は 2.9.2）。AL.create() は OpenAL への希望の表（44100 Hz など）を作るが、読む位置を最初に戻さずに渡す。だから OpenAL は表の終わりの次から「希望・値」の組として読み始めて、0 で始まる組が出るまで先へ読み続ける。たいていはすぐに出て何も起きない。出ないままメモリの終わりに来ると、ゲームごと落ちる（OpenAL64.dll+0x11066。Minecraft のクラッシュレポートは出ず、Java の hs_err_pid*.log だけが残る）。ゲームの起動と、リソースパックの読み直しのたびに起こりうる。FzClient がなくても起こる。
  - 表を渡さない開き方（周波数 -1）に替える。mixin/MixinSoundStart が、音のライブラリ（paulscode の LibraryLWJGLOpenAL）の AL.create() を差し替える（org.lwjgl のクラスは Mixin では変えられない）。希望は今までも一度も届いていなかったので、音は同じ。priority 500：同じ所を書き換えるほかの MOD がいたら、そちらを優先する。
- 開発用テスト：soundqueue（音を SoundStart で開いたかを、起動のときとリソースの読み直しのあとに見る。open() の中身は見ないので、開き方を変えたときの確認にはならない）。落ちなくなったことは別に確認済み：表を「0 がないままメモリの終わりに来る場所」に置く org.lwjgl.BufferUtils に差し替えると、前の開き方では 20 回とも同じ場所で落ち、今の開き方では 20 回とも落ちない（LWJGL の jar は Sealed なので、クラスパスでは jar の代わりに展開したフォルダを使い、その前に差し替えたクラスを置く）。

### 統計の取得元から Bedlify を外した（2.1.4）
- api.bedlify.xyz に接続できない（2026-11-08 と 2026-12-25 に確認。12-25 は別の回線と海外 12 か所からも同じ）。選んでいた人は、しばらく待たされてから結局 Bordic になっていた。replay.bedlify.xyz は入り口が動いているので、サービス全体が終わったとは限らない。
- config/ChoiceSetting.removed(番号, 代わり)：選択肢を途中から抜くときに使う。設定ファイルとプリセットコードには選択肢の番号が入っているので、ただ抜くと後ろの選択肢がずれる。抜いた番号（2 = Bedlify）は代わり（Bordic）として読み、後ろの選択肢（Urchin）は前と同じ番号（3）で保存する。設定ファイルの引っ越しはいらず、2.1.3 以前の人とコードをやり取りしても同じ取得元になる。
- キーなしで全部のゲームが見られる取得元はなくなった（Bordic は Bed Wars・Duels・SkyWars）。/pv の「Bordic にありません」の案内は Hypixel API キーだけをすすめる（Urchin は、普通のキーだと統計を読む許可がないことがある）。代わりの候補だった Abyss（api.abyssoverlay.com）は、キーなしだと 403 で断られる。
- 開発用テスト：relayout（番号 0〜3 を設定ファイル・FZ1・FZ2 から読んだ結果と、書き出す番号）。

## ランチャー
- MOD の自動更新（GitHub Releases の fzclient.json / fzclient.jar）、ランチャー自体の自動更新（electron-updater）。
- MOD ページ：Modrinth と CurseForge から検索・インストール・自動更新。Forge 1.8.9 で動かないもの（全バージョン対応とうたうだけのものも）は出さない。
  - CurseForge は Worker 経由（キーは Worker の Secret）。ただし今のキーは検索 API だけ断られる。
- スクリーンショットのギャラリー。
- スキン：3D プレビュー、ライブラリ（PNG / ドラッグ / プレイヤー名から追加）、Microsoft アカウントのスキン変更、マントの切り替え。
- 最適化：Windows（マウス加速・ゲームモード・録画オフ・高性能 GPU・電源プラン・コアパーキング・マルチメディア設定・前面優先）、ネットワーク（通信制限・LAN の省電力）、NVIDIA（FzClient 専用プロファイル）、Java、ゲーム優先度、FPS 計測（PresentMon）。変える前の値を保存して元に戻せる。
  - 直したバグ：PowerShell の `rv` が Remove-Variable の別名で読み取りが空になっていた／日本語 powercfg の全角コロン／LAN 省電力はドライバーの PnPCapabilities で設定／Add-Content の文字化け／New-Item -Force でキーを作り直していた。
- インストーラー名は 1.0.3 から `FzClient-Launcher-Setup.exe` に固定。

## サーバー（Cloudflare Worker）
- `/hello` `/check` `/bye`：FzClient ユーザーの判定。
- `/cos/*`：コスメティックの保存と取得、自作マントの画像。
- `/cf/*`：CurseForge API の中継。

## 紹介サイト
- 英語のランディングページ（website/）。ダウンロードボタンは GitHub の最新リリースの exe を直接落とす。
