# mterm 設計評価とデバッグ報告 — 2026-09-30

基準: `docs/IMPLEMENTATION_PLAN.md`（実装計画書 v1.0 / 2026-09-29）/ 元設計書 2026-09-05
対象: `oriyu90/mterm` v1.0.0（Full / Modern / Remote の3 app module + 13 core modules）
検証環境: macOS arm64 / JDK21 (Microsoft 21.0.9) / Gradle 9.5.1 / AGP 9.1.1 / NDK 28.2.13676358 / CMake 3.22.1 / compileSdk 36

> 追記 2026-10-09（v1.0.1）: 実機検証で発覚した未配線（§7）を修正。詳細は `docs/DEVICE_ANALYSIS_AND_FIX_PLAN.md` §7 の検証記録を参照。

## 1. 設計評価（計画書 §2 の判断を実装で確認）

| 項目 | 計画判断 | 実装結果 | 判定 |
|---|---|---|---|
| Debian ARM64 を主環境 | 採用（13.7 trixie 固定） | `distribution/manifests/debian-trixie-arm64.json` に id/version/arch/minAppVersion を固定。`RootfsManager` は current.json のみ参照 | PASS |
| PTY ベース Terminal | 採用（stdout reader 否定） | `pty-native` が ptmx→grantpt→fork→setsid→TIOCSCTTY→dup2→exec を JNI で実装。`SessionManager` は PTY handle 経由のみ | PASS |
| non-root=PRoot / root=chroot | 採用（backend 分離） | `ExecutionBackend` interface で完全分離。`ProotBackend` / `ChrootBackend` は argv 配列のみ組み立て、UI は UseCase のみ呼ぶ | PASS |
| RootFS 初回DL | 採用+強化 | NOT_INSTALLED→…→READY 状態機械、`.part` resume 方針、staging 削除・既存 READY 非破壊・`/home` 非上書きをコードと README に明記。SHA-256 恒時比較 + Ed25519（fail-closed）+ traversal 拒否 | PASS |
| ~/Downloads 直結 | 変更（mirror/sync） | `StorageMirrorManager` が SAF tree ↔ mirror 同期。content URI の POSIX 直結なし。conflict は自動上書きせず 3 択。除外既定あり | PASS |
| Claude Code 前提 | 更新（native 優先） | README・UI とも native installer 優先・npm fallback。MCP child process は `ProcessSupervisor` で追跡する方針 | PASS |
| Play-compatible | 再定義（別 module） | `app-remote` が loader 系 4 module に非依存。`NoLoaderCodeTest` で `linux_proot/linux_chroot/rootfs_manager/root_core/libsu` の混入を検証（0 hits） | PASS |
| FGS | 採用+具体化 | `TerminalService` が所有。modern のみ `specialUse` + subtype property。開始はユーザー操作からのみ。0 session で stop。自前通知チャネル | PASS |
| Termux 参照 | 採用（Apache subset のみ） | terminal core はクリーンルーム自作（Apache-2.0 ヘッダ）。Termux ソースの vendor なし。GPL 混入なし。PRoot はバイナリ非同梱・notice 分離 | PASS |
| Android 10+ | 採用（minSdk 28 は manifest 都合） | full のみ minSdk/target 28。`MainActivity` は API<29 で bilingual Unsupported 表示。CI マトリクスは API29+ | PASS |

## 2. 2026-09 前提の反映（§3）

- Play target API 36（R1）: modern/remote は target 36。full は target 28 のまま sideload 専用とし Play に出さない
- W^X（R2/R9）: full legacy で成立→ modern ExecBroker は `ExecBrokerQualifier`（Gate C）で判定。昇格条件をコードコメント化
- 16KB page（R4）: NDK 28.2 + `-Wl,-z,max-page-size=16384` + `scripts/check-elf-alignment.sh`。arm64 23 .so 全て Align 0x4000 を確認
- FGS specialUse（R5）: modern のみ宣言、Play 審査説明を manifest property に内包
- edge-to-edge / large screen（R6）: `enableEdgeToEdge()` + WindowSizeClass 2-pane
- SAF（R7）: Download ルート直結なし、mirror 方式
- phantom process（R8）: 24 警告 / 32 高リスクの soft-limit（hard cap なし）、waitpid 回収、kill-group

## 3. デバッグ記録（実装中に修正した実障害）

1. **AGP 9 built-in Kotlin 衝突** — `Cannot add extension 'kotlin'`。原因は AGP 9.0+ の built-in Kotlin に対して `org.jetbrains.kotlin.android` を適用したこと。対策: 全 module から `kotlin.android` を除去し、`kotlin.compose` / `serialization` のみ + `kotlinOptions` 撤去（[migrate-to-built-in-kotlin](https://developer.android.com/build/migrate-to-built-in-kotlin)準拠）。`legacy-kapt`（AGP 同一 version）へ移行
2. **local.properties 形式誤り** — `android { sdkDir }` 形式で SDK not found。`sdk.dir=` 形式に修正
3. **NDK zip 破損** — `~/.Library` 側 NDK が source.properties 欠落。brew 側の正常 NDK 2.8G をコピーして復旧
4. **libsu 解決不可** — `com.github.topjohnwu.libsu:core:5.2.2` が google/mavenCentral に存在せず（JitPack のみ）。MVP では依存を除去し `RootManager` を純粋 `su -c exit` 検出に変更。将来 libsu 6.x 採用時は tag pin + remote 分離維持
5. **Room 2.6.1 × Kotlin 2.2 メタデータ** — `Provided Metadata version 2.2.0, max 2.0.0`。Room 2.7.1 へ更新して解決
6. **Theme 解決不可** — Compose BOM のみでは `Theme.Material3.*` View リソースが存在しない。全 app テーマを `android:Theme.Material.Light.NoActionBar` 基底に変更（Compose 側で MaterialTheme）
7. **`Os.getpagesize()` 不存在** — Android `android.system.Os` に存在しない。`Os.sysconf(_SC_PAGESIZE)` に修正（modern と統一）
8. **window-size-class experimental** — `calculateWindowSizeClass` に `ExperimentalMaterial3WindowSizeClassApi` の OptIn を追加
9. **check-elf スクリプト非 portable** — mac `head -z` 不可 + `ALIGN`/`Align` 表記差。`awk '$1=="LOAD"'` 方式に修正し 23 .so で PASS

## 4. テスト結果

- `./gradlew testDebugUnitTest`: **101 tests, 0 failures/errors/skipped**（20 XML 集計）
  - session-core 14、linux-core 16、process-supervisor 9、terminal-emulator 17、rootfs-manager（Verifier/Tar/Manager）、linux-proot/chroot argv、root-core capabilities、storage-mirror 6、bridge 5、data CommandJson 2、diagnostics 8、app-full/modern/remote StringsParity（94/37/37 キー parity）、remote NoLoaderCode
- `./gradlew assembleDebug`: **BUILD SUCCESSFUL**（3 APK: full/modern/remote-debug）
- `scripts/check-elf-alignment.sh`: checked=23 fail=0（arm64 全 LOAD Align 0x4000）
- strings parity: full 94/94、modern 37/37、remote 37/37
- remote loader 分離 grep: 0 hits（`NoLoaderCodeTest` でも PASS）
- 実機 matrix（API29/31/33/35-16KB/36 Pixel/36 Samsung/37 lane）はリリース前の手動ゲートとして `mterm.md` に残す（本環境は emulator なしのため device runtime 項目は UNVERIFIED のまま出荷しない）

## 5. 安全設計の確認

- 互換性: full target 28 / modern・remote target 36、minSdk 28/29、compileSdk 36、API28 Unsupported 表示、16KB 対応、adaptive UI
- 既存機能: 破壊的変更なし（新規リポジトリ）。DB version 1、migration は forward-only にしない方針を `MTermDatabase` に文書化
- クラッシュ安全性: malformed ANSI/OSC/UTF-8 は無視して継続、 bounds 検証、staging 失敗時は既存 READY 非破壊、FGS 0 session で停止、mount namespace 不可端末では chroot 無効
- メモリ安全性: JNI の off/len 厳密検査、EINTR リトライ、zombie 回収、PTY write 直列化（Mutex/Channel 方針）、paste rate-limit 方針
- UI 言語: 日英キー完全一致（テストで強制）。システムロケール自動適用、hardcoded 文字列なし方針

## 6. 残タスク（Gate と保守に委譲）

- Gate A: target28 Full 実機で Debian nested exec（bash→python subprocess、node child）、PTY Ctrl+C/Z/resize/EOF
- Gate B: npx vite 実機 localhost
- Gate C: ExecBroker が 10/12/15/16 + Pixel/Samsung + 16KB で成立するまで modern を昇格しない
- Gate D: private namespace 不可端末では Root ボタンを出さない（実装済み gate を実機で確認）
- Gate E: secret redaction / license / signature / 16KB / process stress が全 PASS するまで公開しない（本報告で CI 可能な項目は PASS、実機項目は `mterm.md` へ）

## 7. v1.0.1 実機検証後の訂正（2026-10-09 / Android 16 LENOVO TB710FU）

v1.0.0 の本報告には「実装」と「動作」の混同があった。下記は実機で反証され、v1.0.1 で修正した:

1. **PTY spawn 未配線**: JNI 自体は健全だったが、全 backend の `spawn()` が `UnsupportedOperationException` で、呼び出し元が存在しなかった。`core/pty-runtime`（`PtyProcess` + `PtyRuntime.spawn/probe`）と `core/terminal-session`（`TerminalSessionHost`）を新設し、backend へ `spawn(prepared, rows, cols)` を実装した
2. **Terminal Emulator 未使用**: `MainActivity` は placeholder のみだった。`TerminalService` が host を所有し、`TerminalView`（`Text` 行レンダリング）で描画・入力・リサイズする構成に変更した
3. **SessionManager 二重管理**: service と ViewModel が別インスタンスを持っていた。service の host を正本とし、ViewModel は Flow でミラーする（初版ではスナップショットコピーで UI が更新されない不具合もあり、collector 直結で修正）
4. **描画クラッシュ**: `Canvas#drawText` は初回 0 サイズで `IllegalArgumentException`（実機で FATAL を確認）。`Text` 行描画へ変更し解消
5. **診断の非実測**: PTY/app-data exec/nested exec を実 probe 化（いずれも Android 16 で PASS）。PRoot/Debian は未導入を正直に表示
6. **rootfs 署名鍵**: Ed25519 鍵ペアを発行。秘密鍵は common-rules-document の `keystores/mterm-rootfs-ed25519.private.pem`、公開鍵のみ `RootfsKeys` に埋め込み。署名は `scripts/sign-rootfs.py`
7. **日英 per-app 対応**: `localeConfig`（en/ja）を 3 app に追加。実機の per-app `ja-JP` で全画面日本語を確認

v1.0.1 の到達点: 115 unit tests PASS（101→+14）、assembleRelease 3 APK（署名済み・16KB PASS）、Android 16 実機で Android shell の対話動作を確認。残件は `mterm.md` §4（Android 11 実機、rootfs 実配布、Bridge UDS 本体、SAF 実同期）。

## 8. v1.4.0 (2026-12-01) — UX 6要件・バックグラウンド実行

**対象計画**: `docs/ATERM_UX_BACKGROUND_STORAGE_PLAN.md`（6要件）
**バージョン**: v1.4.0 / versionCode 10400（全 3 app 共通）
**ビルド**: `./gradlew testDebugUnitTest` → **304 tests, 0 failures/errors/skipped**
**リリース APK**（署名済み・apksigner 検証済み・cert CN=Yuki Orita, OU=mterm, O=Studio RIZI、SHA-256 `57:36:82:84:2D:DE:52:A7:35:8C:12:34:0F:7D:07:00:93:ED:16:B2:45:7C:25:1B:D4:E6:64:F7:25:4F:00:21`、v1.3.0 と同一証明書）:
- `mterm-full-1.4.0.apk`   SHA-256 `1248735ff2f79d7b6976c8826e8f816c24ab0e0ee76431d42e177dd58f64a668` (9.6MB)
- `mterm-modern-1.4.0.apk` SHA-256 `89a7f4095a6ad49702c80479740c7cc8e28e6c24936ed4017d75562f04ddafd0`
- `mterm-remote-1.4.0.apk` SHA-256 `1008ec8299ad15e6ea77ae4dbe9a0d1f5a6c0074f53a16529ea74e9c4c98da26`
**16KB page**: `scripts/check-elf-alignment.sh` checked=46 fail=0（`ANDROID_HOME`/`ANDROID_SDK_ROOT` 対応済み）

### 8.1 要件ごとの実装・検証マトリックス

| # | 要件 | 実装サマリ | 検証結果 |
|---|---|---|---|
| 1 | ターミナルスクロール＋常時表示右スクロールバー（20dp track、最小 48dp thumb）ドラッグ＋タップジャンプ、新出力自動追従（stick-to-bottom：ユーザーが離れると停止、戻ると再ピン） | 純粋関数 `TerminalScrollbarMath`（単体テスト 39 含 `isPinnedToBottom`）、Compose `pointerInput` は `(maxValue, thumbSizePx, trackHeightPx)` で key 付け再捕捉、follower は `snapshotFlow { scroll.maxValue }.collect { scrollTo(max) }`、ピン判定はスクロールジェスチャ終了時のみ（`scroll.isScrollInProgress` の true→false 遷移） | 実機 TB710FU（タブレット）でスクロール・バー表示・追従 OK。エミュレータ（phone、API 34）で `seq 1 200` 自動到達・track tap・thumb drag・離脱後非追従・戻りで再追従 全 PASS |
| 2 | 通常 IME 入力（隠し 1dp `BasicTextField`、合成はローカル保持、コミット差分は `extractCommittedDelta` で DEL＋UTF-8 suffix、ハードウェアキー Enter/Backspace/Tab/Escape/矢印は直接送信） | `TerminalImeDiffTest` 追加。Gboard 合成中の視覚確認は実機で実施済み（かな入力中のアンダーライン表示確認） | エミュレータ（LatinIME）で ASCII 入力 PASS。実機（Gboard）での確定・貼り付けは USB 切断で中断 → **残件** |
| 3 | 下部「タップでキーボード表示」ヒント削除、Terminal card header に「Keyboard」チップ（`focusRequester` + `keyboardController.show()`） | 実装完了 | 実機・エミュレータ両方でチップ動作確認、ヒント非表示確認 |
| 4 | ストレージガイド Web（studio-rizi、JA/EN/ZH/PT）＋アプリ内ロケール対応リンクボタン（JA→`/projects/mterm/storage/`、非JA→`/projects/mterm/en/storage/`、Cloudflare Pages は Accept-Language ルーティングなし） | `StorageScreen` に実装 | 実機 per-app ja/en でリンク先切替確認 |
| 5 | 電話専用トッププルダウン Session Shutter（`smallestScreenWidthDp<600`、`isPhoneFormFactor`）閉: 水平チップ＋固定「+」メニュー（Android/Debian）開: `FlowRow` ラップスクロール（Close selected / New Android / New Debian PRoot / Stop all / New root chroot / Linux setup / Storage / New SSH）、ドラッグ開閉、terminal は下に固定。タブレット（≥600dp）は `TabletDesktopLayout` 抽出で変更なし | `PhoneShutterHelperTest` 追加（`rememberUpdatedState` で stale capture 修正） | エミュレータ phone（1080x1920 420dpi、sw≈393dp）で全 matrix PASS：開閉・+メニュー・Android shell 作成・チップ操作・スクロール。実機タブレットで 2-pane 不変確認 |
| 6 | バックグラウンド実行：単一 non-reference-counted `PARTIAL_WAKE_LOCK "mterm:terminal_sessions"`（`WakeLockManager`）、session≥1 で保持・0/onDestroy で解放、`WAKE_LOCK` permission 3 manifest 追加、FGS 挙動不変、免責: force-stop/OEM battery/Doze は保証外 | `WakeLockManagerTest` 15（Robolectric）追加。`setReferenceCounted(false)` 修正済み | 実機・エミュレータで `dumpsys power` 確認（背面時保持・stop-all で size=0・FGS isForeground=true・Home 後 session 生存） |

### 8.2 デバッグ記録（本ラウンドで実機・エミュレータ検証中に発見・修正した実障害）

| # | 現象 | 原因 | 修正 |
|---|---|---|---|
| a | `app-modern`/`app-remote` `AndroidManifest.xml` で `xmlns:android` URI が不正 → ビルド失敗 | `http://schemas.android.com/apk/res/android` 以外の URI が混入 | 正規 URI に復元 |
| b | `WakeLockManager` が存在しない `isReferenceCounted` プロパティを参照 → コンパイルエラー | 古い API 参照 | `setReferenceCounted(false)` に修正 |
| c | **CRASH（実機確認）**: `TerminalService` のフィールド初期化子で `WakeLockManager(applicationContext)` を呼び出し、Service attach 前に `NullPointerException` | `applicationContext` が attach 時点でしか有効でない | `lateinit` + `onCreate` 内初期化（modern/remote と同一パターン） |
| d | スクロールバーのタップ/ドラッグが無反応 | Compose `pointerInput(Unit)` が捕捉値変更で再起動しない（`SuspendPointerInputElement.update` は key/class 変更時のみリセット）。初回合成時 `maxValue=0` が永続捕捉 | `pointerInput` を `(maxValue, thumbSizePx, trackHeightPx)` で key 付け |
| e | Shutter ハンドルのドラッグ方向が初回切替後に凍結 | `open`/`onToggle` の stale capture | `rememberUpdatedState(open)` / `rememberUpdatedState(onToggle)` で最新参照 |
| f | stick-to-bottom が一度も engage しない | (i) tick-keyed effect が layout 更新（`maxValue` 反映）より前に走る（burst case）。(ii) ピンサンプラが初回合成時 `value=0`（content は既に overflow、`max=264`）で走り `pinned=false` を確定し、以降 follow 永続解除（device log: `SAMPLER: value=0 max=264 ... pinned=false`） | ピン判定をスクロールジェスチャ終了時のみ（`snapshotFlow { scroll.isScrollInProgress }.distinctUntilChanged().filter { !it }`）に限定。フォロワーは `snapshotFlow { scroll.maxValue }.collect { scrollTo(it) }` でコンテンツサイズ変更ごとに再試行 |

### 8.3 テスト結果

- `./gradlew testDebugUnitTest`: **304 tests, 0 failures/errors/skipped**（従来 265→+39）
  - 新規: `TerminalScrollbarMathTest` (39、含 `isPinnedToBottom`)、`TerminalImeDiffTest`、 `PhoneShutterHelperTest`、 `WakeLockManagerTest` (15、Robolectric)
  - 既存: `StringsParityTest` は JA/EN キー完全一致を継続強制
- `./gradlew assembleRelease`: **BUILD SUCCESSFUL**（3 APK 署名済み）
- `scripts/check-elf-alignment.sh`: checked=46 fail=0
- 実機検証 matrix:
  - **TB710FU（Android 16 / API 36 / tablet / arm64）**: 起動クラッシュ修正済（clean launch、TerminalService bind）、タブレット 2-pane 不変、スクロール/バー/キーボードチップ/ヒント非表示/日英描画 OK、Gboard 合成視覚確認（かな入力中アンダーライン）
  - **Emulator phone（API 34 x86_64 / 1080x1920 420dpi / sw≈393dp）**: shutter 全 matrix PASS、Android shell 作成、`seq 1 200` 自動追従・track tap・thumb drag・離脱非追従・キーボード入力・ヒントなし・per-app locale・wake lock 背面保持・FGS foreground・Home 後生存・stop-all で lock 解放（Wake Locks: size=0）

### 8.4 安全設計の確認（v1.4.0 追加分）

- **Wake Lock**: 単一 `PARTIAL_WAKE_LOCK`、reference-counted でない（`setReferenceCounted(false)`）、session カウントベース保持/解放、onDestroy で確実解放、`WAKE_LOCK` permission は正当な用途のみ（terminal セッション維持）、FGS への影響なし、免責明記（force-stop/OEM battery/Doze 不保証）
- **Phone Shutter**: `smallestScreenWidthDp<600` かつ `isPhoneFormFactor` で厳密ガード、タブレットレイアウトは `TabletDesktopLayout` 抽出で物理分離・回帰不可
- **IME 差分**: `extractCommittedDelta` は合成中のコードポイント削除を `DEL`（`0x7F`）連打＋確定 suffix（UTF-8）に変換、terminal 側は通常の DEL として処理、hardware キーは合成バイパスで即時送信
- **スクロールバー数学**: 純粋関数（副作用なし・状態なし）、39 単体テストで境界/丸め/ピン判定を網羅、Compose 側は `pointerInput` key 更新で stale capture 排除
- **16KB page**: 46 ELF 全 PASS、スクリプトは `ANDROID_HOME`/`ANDROID_SDK_ROOT` 両対応で CI/CD 移植性確保

### 8.5 残タスク・未検証項目（正直に記載）

| 項目 | 状況 | 理由 / 対応 |
|---|---|---|
| 実機 Gboard での日本語確定・貼り付け E2E | **未完了** | USB 切断で中断。ロジックは `TerminalImeDiffTest` でカバー、合成描画は実機で視覚確認済み。次回実機接続時に実施 |
| SOV40（Android 11 / API 30）実機検証 | **未接続** | デバイス未入手。v1.3.0 時点でも未検証のまま継続中 |
| Phone UI 実機検証 | **エミュレータのみ** | 物理 TB710FU はタブレット（sw≥600dp）のため shutter 非表示。実機 phone は未入手 |
| 計画書の Compose UI テスト（`PhoneShutterLayoutTest`） | **未実装・代替済み** | プロジェクトに Compose UI テスト infra なし。純ヘルパーテスト（`PhoneShutterHelperTest`）＋エミュレータ E2E で代替、計画書逸脱として文書化 |
