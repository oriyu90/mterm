# ATERM UX・バックグラウンド・ストレージ統合実装計画

**策定日**: 2026-11-29  
**対象**: `app-full`（フル機能ターミナル）、`app-modern`、`app-remote` の 3 サービス全体  
**前提**: 現在のリリースコードは v1.3.0/10300（a79a5cc）。既存テーマ・部品・リソースを流用し、新規 core/ui モジュールやテーマトークン再設計は**行わない**。変更は `app-full` の `TerminalView`/`TerminalCard`/`MainActivity`/リソース中心、`core/session-core` は wake-lock ヘルパー最小限のみ。

---

## 要件概要（6 点）

| # | 要件 | 対象範囲 | 根拠コード |
|---|---|---|---|
| 1 | 常時表示ドラッグ可能スクロールバー（右端）＋実スクロール修正 | app-full `TerminalView` | `BasicTextField.fillMaxSize()` が `Column.verticalScroll` を覆いジェスチャー横取り |
| 2 | 通常 IME 全角/半角日本語入力（Password 限定撤廃） | app-full `TerminalView` | `KeyboardType.Password` で Gboard が半角英数固定、合成中テキスト送信・ペースト重複のバグ |
| 3 | 下部タップヒント撤去・TerminalCard ヘッダーのキーボードアクション化 | app-full `TerminalCard`/`TerminalView` | `tap_terminal_hint` が最後行を隠す、overlay 非推奨 |
| 4 | 公開 Web ストレージガイド（静的 HTML）＋アプリ内任意リンク | 別リポ `studio-rizi`（JA/EN/ZH/PT） | 現行 `StorageScreen` は操作のみ、正確なパス/同期/除外/私有ストレージ未記載 |
| 5 | 電話専用トッププルダウンシャッター（smallestScreenWidthDp < 600） | app-full `MainActivity`/`TerminalCard` | 現状はタブレット/電話同一レイアウト、電話でセッション選択・操作が狭い |
| 6 | Foreground Service + 非参照カウント `PARTIAL_WAKE_LOCK`（セッション存在時のみ） | 全 3 サービスの `TerminalService` | 現行 FGS はあるが wake-lock なし、OEM kill 耐性の約束はしない |

---

## 1. 常時表示ドラッグ可能スクロールバー＋実スクロール修正

### 1.1 根本原因

`TerminalView.kt:184-292` の `Box` 内で：

```kotlin
Column(modifier = Modifier.fillMaxWidth().verticalScroll(scroll)) { ... }  // スクロール可能な端末出力
BasicTextField(modifier = Modifier.fillMaxSize()...)  // 不可視 IME フィールドが全面被覆
```

- `BasicTextField.fillMaxSize()` が `Column` の上に重なり、タッチ/ドラッグジェスチャーを横取り
- `verticalScroll(scroll)` が機能せず、スクロールバーも表示されない
- 現行の `rememberScrollState()` は内部状態のみで UI 表示なし

### 1.2 修正方針

**最小変更**: `BasicTextField` を **1dp 高の透明だが接続されたフィールド** に縮小し、スクロール列の**外**（`Row` の右側または `Box` の下層）に配置。ターミナル面全体を `Modifier.pointerInput` でタップ→フォーカス要求とする。右端に常時表示のカスタムスクロールバー（ドラッグ/タップ/フリング対応）を追加。`verticalScroll(scroll)` はそのまま生かす。

### 1.3 具体的ファイルレベル手順（app-full）

#### `TerminalView.kt`
1. **レイアウト再構成** (`TerminalView` composable)
   - `Box` → `Row` に変更：左 `Column(Modifier.fillMaxWidth().verticalScroll(scroll))` + 右 `Scrollbar`
   - `BasicTextField` を `Modifier.height(1.dp).fillMaxWidth().alpha(0f)` で透明化し、`focusRequester` 保持。`pointerInput` でターミナル面タップ時 `focusRequester.requestFocus()`
   - `BasicTextField` は `Row` の外（`Column` の後ろ）に `Box` で重ねず、**スクロール列と並列**に配置しジェスチャー競合を完全排除

2. **カスタムスクロールバー実装** (同ファイル内 `private` composable)
   - `scroll` から `maxValue`, `value`, `viewportSize` 取得
   - サムサイズ = `viewportSize / contentSize * trackHeight`（最小 48dp タッチターゲット）
   - `pointerInput` でドラッグ追従、`onPointerEvent(Scroll)` でホイール/フリング連動
   - 常時表示（`alpha = 1.0`）、テーマ色対応（`MaterialTheme.colorScheme.onSurfaceVariant` など）
   - `semantics { scrollable }` でアクセシビリティ対応

3. **自動スクロール（stick-to-bottom）ロジック保持**
   - `LaunchedEffect(tick)` で `scroll.value >= scroll.maxValue - SCROLL_STICK_PX` なら `scrollTo(maxValue)` 継続

#### `TerminalCard.kt`
- `TerminalView` 呼び出し側で `BasicTextField` を持たせない（`TerminalView` 完結に変更）
- `tap_terminal_hint` 文字列リソース削除（要件 3 で対応）

### 1.4 安全不変条件

| 項目 | 条件 |
|---|---|
| クラッシュ | `BasicTextField` 1dp でも `focusRequester.requestFocus()` 成功、IME 表示 |
| メモリ | スクロールバー描画のみ（ビットマップなし）、`remember` リークなし |
| IME | 合成中テキスト送信防止（要件 2 併せて修正）、ハードウェアキー通過 |
| セッション | 切替時 `remember(emulator)` で `imeBuffer` リセット、prefix-diff 漏洩なし |

### 1.5 単体テスト（純粋関数）

- `TerminalScrollbarMathTest.kt`: `thumbSize(viewport, content, track)`, `thumbOffset(value, max, track, thumbSize)`, `valueFromDrag(dragY, track, thumbSize, max)` の境界値（0, max, overscroll, 微小コンテンツ）

---

## 2. 通常 IME 全角/半角日本語入力

### 2.1 根本原因

`TerminalView.kt:233-291` の `BasicTextField` 設定：

```kotlin
keyboardOptions = KeyboardOptions(
    keyboardType = KeyboardType.Password,  // Gboard: 半角英数のみ、変換・候補なし
    autoCorrectEnabled = false,
    imeAction = ImeAction.Go,
)
```

- `Password` タイプは日本語 IME で**全角/半角切替・変換・候補表示を完全無効化**
- `onValueChange` の `commonPrefixWith` diff は「合成中（composing）」テキストも含めて送信 → 未確定文字が PTY へ流れる
- ペースト時 `imeBuffer` 全置換で diff 計算が壊れ、重複断片化
- `onGo` で `imeBuffer = ""` クリアだが、IME により再合成開始時に古い状態から再開し二重送信

### 2.2 修正方針

**`KeyboardType.Text`（通常テキスト）使用**、**専用の「直近確定済みプレーンテキスト」を別状態で保持**し、合成中は PTY へ送らない。合成終了時に「直前の確定テキスト」と `next.text` を比較し、DEL/suffix のみ送信してから確定テキストを更新。クリアは安全な submit（`onGo` で合成なし時）／セッション切替時のみ。`TextFieldValue.composition` と `TextRange` を正しく扱う。

### 2.3 具体的ファイルレベル手順（app-full）

#### `TerminalView.kt`
1. **状態定義変更**
   ```kotlin
   // 旧: var imeBuffer: String
   // 新: 
   var imeState by remember(emulator) { mutableStateOf(TextFieldValue("")) }
   var lastCommittedText by remember(emulator) { mutableStateOf("") }  // 直近確定済みプレーンテキスト
   ```

2. **`BasicTextField` 置換**
   ```kotlin
   BasicTextField(
       value = imeState,
       onValueChange = { next ->
           when {
               next.composition != null -> {
                   // 合成中：送信なし、state だけ更新
                   imeState = next
               }
               imeState.composition != null && next.composition == null -> {
                   // 合成終了＝確定コミット：lastCommittedText と next.text を比較
                   val committed = extractCommittedDelta(lastCommittedText, next.text)
                   committed?.let { onInput(it.toByteArray(Charsets.UTF_8)) }
                   lastCommittedText = next.text
                   imeState = next
               }
               else -> {
                   // 通常編集/ペースト（合成なし→合成なし）：lastCommittedText と next.text を比較
                   val committed = extractCommittedDelta(lastCommittedText, next.text)
                   committed?.let { onInput(it.toByteArray(Charsets.UTF_8)) }
                   lastCommittedText = next.text
                   imeState = next
               }
           }
       },
       keyboardOptions = KeyboardOptions(
           keyboardType = KeyboardType.Text,  // 通常 IME
           autoCorrectEnabled = false,
           capitalization = KeyboardCapitalization.None,
           imeAction = ImeAction.Go,
       ),
       keyboardActions = KeyboardActions(onGo = {
           // 安全な submit：合成なし時のみ Enter 送信してクリア
           if (imeState.composition == null) {
               onInput(byteArrayOf(0x0D))
               imeState = TextFieldValue("")
               lastCommittedText = ""
           }
       }),
       singleLine = true,
       modifier = Modifier
           .fillMaxWidth()
           .height(1.dp)  // 1dp 透明フィールド
           .alpha(0f)
           .focusRequester(focusRequester)
           .onFocusChanged { hasFocus = it.isFocused }
           .onKeyEvent { ... },  // 既存ハードウェアキー処理維持
       textStyle = TextStyle(color = Color.Transparent, fontSize = 1.sp),
       cursorBrush = SolidColor(Color.Transparent),
   )
   ```

3. **純粋関数 `extractCommittedDelta(oldCommitted: String, newText: String): String?`** (同ファイル `private`)
   - `commonPrefixWith` で最長共通接頭辞を取得
   - 削除分 = `oldCommitted.length - common` → DEL (0x7F) × 削除数
   - 追加分 = `newText.substring(common)` → UTF-8 bytes
   - 両方空なら `null`、それ以外は結合したバイト列を文字列化して返却（呼び出し側で `toByteArray`）
   - 合成中判定は呼び出し側で行うため、この関数は「確定テキスト同士の diff」のみ担当

4. **ペースト安全化**
   - ペーストは `composition == null` の単一 `onValueChange` で来るため、通常編集パスで処理
   - `lastCommittedText` ベースの diff なので重複断片化なし

5. **クリアタイミング厳格化**
   - `onGo` では合成なし時のみ Enter 送信＋両状態クリア
   - セッション切替時 `remember(emulator)` で `imeState` / `lastCommittedText` ともにリセット

#### `TerminalKeyEncoder.kt` / 既存ハードウェアキー処理
- 変更なし（`onKeyEvent` で `Key.Enter` 等を即時バイト送信）

### 2.4 安全不変条件

| 項目 | 条件 |
|---|---|
| クラッシュ | `TextFieldValue` 不変、null 安全、合成中 null 返却で PTY へ不正バイトなし |
| メモリ | `imeState` / `lastCommittedText` 1 セッション 1 個、`remember(emulator)` で切替時破棄 |
| IME | 全角/半角/変換/候補/手書き/音声入力すべて正常、合成中テキスト PTY 到達なし |
| ペースト | 大量テキスト（>10KB）でも 1 回の diff で suffix のみ送信、重複なし |
| ハードウェアキー | Ctrl/Alt/矢印/Tab/Esc/Enter/Backspace 従来通り即時送信、IME 経由せず |
| セッション | 切替時 `remember(emulator)` で状態リセット、他セッションへの漏洩なし |

### 2.5 単体テスト（純粋関数）

新規 `TerminalImeDiffTest.kt`（`app-full/src/test`）：

```kotlin
@Test fun `commit only on compose end`() { ... }
@Test fun `paste diff suffix only`() { ... }
@Test fun `backspace emits DEL`() { ... }
@Test fun `composing returns null`() { ... }
@Test fun `hardware keys bypass IME`() { ... }  // 統合テスト寄り
```

既存 `StringsParityTest` で JA/EN 文字列キー網羅性継続確認。

---

## 3. 下部タップヒント撤去・TerminalCard ヘッダーのキーボードアクション化

### 3.1 現状

`TerminalCard.kt:740-744`:
```kotlin
Spacer(Modifier.height(4.dp))
Text(stringResource(R.string.tap_terminal_hint), style = MaterialTheme.typography.bodySmall)
```
- 最後の出力行を視覚的に隠す（特に電話縦画面で深刻）
- `tap_terminal_hint` = "Tap the terminal to show the keyboard." / 「ターミナルをタップしてキーボードを表示します。」

### 3.2 修正方針

**ヒント完全削除**。代替として **`TerminalCard` 自身のヘッダー行（Find/Links の隣）にキーボード表示ボタン**を追加。そのボタンは当該 `TerminalView` の `focusRequester` に直接ワイヤリング。グローバル `TTopBar` や `CompositionLocal` は変更しない。

### 3.3 具体的ファイルレベル手順（app-full）

#### `TerminalCard.kt`
1. 行 740-744 削除（`Spacer` + `Text(tap_terminal_hint)`）
2. ヘッダー行（`Find`/`Links` チップがある `Row`）に追加:
   ```kotlin
   TFilterChip(
       selected = false,
       onClick = { focusRequester.requestFocus() },
       label = { Text(stringResource(R.string.keyboard)) },
       // または Icon 付き: Icons.Filled.Keyboard
   )
   ```
3. `TerminalView` に `focusRequester: FocusRequester` パラメータ追加、`TerminalCard` で `remember { FocusRequester() }` 生成して渡す
4. `TerminalView` 側で受け取った `focusRequester` を `BasicTextField` の `focusRequester` に使用

#### `TerminalView.kt`
- `focusRequester: FocusRequester` パラメータ追加（デフォルト `remember { FocusRequester() }` で後方互換）
- `BasicTextField` の `focusRequester` に使用

#### `strings.xml` / `strings-ja.xml`
1. `keyboard` 追加: "Keyboard" / "キーボード"
2. `tap_terminal_hint` 削除

### 3.4 安全不変条件

| 項目 | 条件 |
|---|---|
| クラッシュ | `focusRequester` null 非許容、呼び出し側で必ず生成 |
| タッチターゲット | ヘッダー追加ボタン 48dp 以上（`TFilterChip` 既に `defaultMinSize(minHeight = 48.dp)`） |
| アクセシビリティ | `contentDescription` 必須、TalkBack で「キーボード、ボタン」読み上げ |
| JA/EN 完全性 | 新規キー両言語追加、`StringsParityTest` PASS |

---

## 4. 公開 Web ストレージガイド＋任意アプリ内リンク

### 4.1 要件整理

- **形式**: 静的 HTML（Markdown/GitHub Pages **不使用**）
- **言語**: JA / EN / ZH / PT（4 言語）
- **配置**: 別リポ `studio-rizi`（`/Users/user/Documents/名称未設定フォルダ/aterm改修/studio-rizi`）
- **内容**: 正確なパス/同期/除外/私有ストレージ
- **アプリ内**: 任意リンク（`StorageScreen` 等から `Intent.ACTION_VIEW` で開く）

### 4.2 正確な仕様（実装コード基準）

| 項目 | 実態（コード基準） | 記載内容 |
|---|---|---|
| SAF ゲスト側マウントパス | `SafSyncEngine.kt:20-22` `mountIdFor` → `shared/<mountId>/mirror/` | `/mnt/shared/` は **プロジェクション先**。ゲストからは `/mnt/shared/<mountId>/mirror/` 以下が見える |
| インボックス | `MainActivity.kt:188-190` `InboxBridge` → `shared/inbox/` | `/mnt/shared/inbox/` に他アプリ共有ファイルが着弾、Debian セッションで利用可能 |
| Debian ホーム | `TerminalViewModel.kt:223` `LinuxEnv.baseEnv("/home/user")` | Debian 起動時 CWD = `/home/user` |
| 同期方向 | `SafSyncEngine.kt:17-24` | **Android (SAF) → Linux (mirror)** のみ。逆方向は競合解決時のみ（KEEP_LINUX/DUPLICATE） |
| 除外パターン | `SyncExcludes.kt:5` `DEFAULT = ["node_modules/", ".git/", "build/", ".venv/", "*.part"]` | ディレクトリ名完全一致・拡張子サフィックス一致・パス完全一致 |
| ファイル上限 | `SafSyncEngine.kt:32-33` `MAX_FILES=1000`, `MAX_FILE_BYTES=32MB` | 1 回同期 1000 ファイル・32MB 超はスキップ（次回以降継続） |
| ジャーナル | `StorageMirrorManager.kt:107-115` `sync.journal.jsonl`、最新 500 行保持 | 監査証跡・再同期基準 |
| 競合検出 | `StorageMirrorManager.kt:39-48` | 前回同期以降両側変更かつ mtime 異なる場合 |
| 私有ストレージ | `LinuxPaths.kt`（要確認） | `filesDir/shared/` 以下はアプリ私有、アンインストールで消失。SAF ミラーのみ永続 |

### 4.3 実装手順

#### 別リポ `studio-rizi` で静的 HTML 作成
```
studio-rizi/
├── index.html          # ランディング / 言語選択
├── ja/
│   └── storage-guide.html
├── en/
│   └── storage-guide.html
├── zh/
│   └── storage-guide.html
├── pt/
│   └── storage-guide.html
├── assets/
│   ├── style.css
│   └── script.js       # 言語切替・アンカージャンプのみ（JS 最小）
└── CNAME / deploy.yml  # GitHub Pages 等デプロイ設定（任意）
```

- 各言語ファイルは**同一構造・同一アンカー**（`#paths`, `#sync`, `#excludes`, `#limits`, `#conflicts`, `#journal`, `#private`, `#inbox`）
- `hreflang` リンクで言語切替、ブラウザ `Accept-Language` で初期表示自動判定
- 画像・動画なし、テーブル・コードブロックのみ、軽量・オフライン可

#### アプリ内リンク追加（app-full `StorageScreen.kt`）
1. `strings.xml` に `storage_guide_url` 追加（EN/JA）
   - 例: `https://studio-rizi.github.io/storage-guide/`（デプロイ後確定）
2. `StorageScreen` ヘッダーまたはフッターに `TTextButton("ストレージガイドを開く")` 追加
   - `onClick = { openUrl(context, url) }`（既存 `openUrl` ユーティリティ流用）

#### 多言語対応
- `studio-rizi` 側で 4 言語 HTML 作成
- アプリ側 `LocaleListCompat.getDefault().first().language` で言語判定、適切なサブパスへ誘導

### 4.4 検証

- HTML バリデーション（W3C validator）
- 4 言語全アンカー到達・内容正確性（コードと照合）
- アプリ実機でリンクタップ→ブラウザ起動→正しい言語表示

---

## 5. 電話専用トッププルダウンシャッター（smallestScreenWidthDp < 600）

### 5.1 現状分析

- `MainActivity.kt:174-327` `MTermRoot` で `windowSize.widthSizeClass == Expanded || orientation == LANDSCAPE` なら `sideBySide = true`（左右分割）
- 電話縦画面（`Compact` width）は `Column` で `SessionListPane` + `SessionDetailPane` 縦積み
- `SessionListPane` (341-468) にセッションチップ・操作ボタン群が全配置
- `SessionDetailPane` (485-542) に `TerminalCard` + `SplitRow` + `StatusCards`
- **問題**: 電話縦で `SessionListPane` が画面大半を占有、ターミナル領域が極小。セッション切替・新規作成・停止等が常時表示されて冗長

### 5.2 設計方針

**`smallestScreenWidthDp < 600`（= 電話）を縦横問わず判定**し、トッププルダウンシャッターを導入。タブレット（`>= 600dp`）は現行レイアウト（`sideBySide` 分岐含む）を**完全に維持**。

#### シャッター仕様

| 状態 | 内容 |
|---|---|
| **閉** | 水平スクロール可能なセッションチップ（`LazyRow`、現行 `SessionListPane` のチップ部分流用）<br>右端に「+」ボタン → Debian/Android/SSH 選択メニュー（`DropdownMenu`）<br>**チップ選択してもシャッターは開かない**（選択状態のみ更新、ターミナル詳細は常時下部に表示） |
| **開** | 明示的開閉ハンドル（ドラッグバー、48dp 高、アクセシビリティ `role=Button` `stateDescription="シャッター"`）<br>展開時: 選択セッション閉じる / 新規 Android / 新規 Debian / すべて停止 / ルート・セットアップ・ストレージ・SSH<br>**ターミナル詳細（TerminalCard + SplitRow + StatusCards）は開閉両状態で常時下部に表示** |
| **ハンドル** | 常時表示（閉時も薄く表示）、ドラッグ/タップで開閉、`semantics { expandable }` |

#### 既存部品流用

- `TFilterChip`（セッションチップ）、`TButton`（操作）、`TCard`（ターミナル/ステータス）、`TTopBar`（ヘッダー）
- Hallmark ルーブリック: 48dp タッチターゲット、8dp 間隔、適応ガター（compact 16dp）、最小インタラクティブサイズ

### 5.3 具体的ファイルレベル手順（app-full）

#### `MainActivity.kt` - `MTermRoot` 修正

1. **画面分類判定** 追加
   ```kotlin
   val isPhone = LocalConfiguration.current.let { config ->
       config.smallestScreenWidthDp < 600
   }
   ```

2. **シャッター状態** `var shutterOpen by remember { mutableStateOf(false) }`、`var selectedSessionId by rememberSaveable { mutableStateOf<String?>(null) }`

3. **レイアウト分岐**
   - `if (isPhone) PhoneShutterLayout(...) else TabletDesktopLayout(...)`

#### 新規 `PhoneShutterLayout.kt` (同パッケージ `ui`)

```kotlin
@Composable
fun PhoneShutterLayout(
    vm: TerminalViewModel,
    palette: TerminalPalette,
    termHeight: Dp,
    gutter: Dp,
    onNavigate: (String) -> Unit,  // "settings" | "storage" | "diagnostics" | "linux" | "ssh"
) {
    val sessions by vm.sessions.collectAsState()
    var shutterOpen by remember { mutableStateOf(false) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var splitId by rememberSaveable { mutableStateOf<String?>(null) }
    var sshOpen by remember { mutableStateOf(false) }
    var newSessionMenu by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        // シャッターハンドル（常時表示）
        ShutterHandle(
            open = shutterOpen,
            onToggle = { shutterOpen = !shutterOpen },
            onDrag = { shutterOpen = it }
        )

        // 閉状態: 水平チップ列 + [+] メニュー
        // 開状態: 操作ボタン群
        // いずれも Column 内で並列、下部に TerminalCard 等が常時続く

        if (shutterOpen) {
            // 開: 操作行
            ShutterActions(
                selectedId = selectedId,
                sessions = sessions,
                onCloseSelected = { selectedId?.let { vm.stopSession(it) } },
                onNewAndroid = { vm.newAndroidShell(context) },
                onNewDebian = { vm.newDebianProot(context) },
                onStopAll = { vm.stopAll(context) },
                onLinuxSetup = { onNavigate("linux") },
                onStorage = { onNavigate("storage") },
                onSsh = { sshOpen = true },
                onNewSessionMenu = { newSessionMenu = true },
            )
        } else {
            // 閉: 水平チップ列
            ShutterChips(
                sessions = sessions,
                selectedId = selectedId,
                onSelect = { selectedId = it },  // シャッター開かない
                onNewSessionMenu = { newSessionMenu = true },
            )
        }

        // 共通: ターミナル詳細（常時表示）
        SessionDetailPane(
            vm = vm,
            termHeight = termHeight,
            palette = palette,
            gutter = gutter,
            sessionId = selectedId,
            splitId = splitId,
            onSplitChange = { splitId = it },
        )
    }
}
```

**閉状態 UI** (`ShutterChips`):
- `Row(Modifier.fillMaxWidth().padding(gutter).horizontalScroll(rememberScrollState()))`
- `LazyRow` でセッションチップ（`TFilterChip`、選択状態連動、`onClick = { selectedId = it }`）
- 右端 `TButton(onClick = { newSessionMenu = true }) { Text("+") }`
- `DropdownMenu(expanded = newSessionMenu, onDismissRequest = { newSessionMenu = false })` でセッション種別表示

**開状態 UI** (`ShutterActions`):
- `Column` / `LazyRow` で操作ボタン群（現行 `SessionListPane` のボタン群流用）
- 選択中を閉じる / 新規 Android / 新規 Debian / すべて停止 / ルート・セットアップ・ストレージ・SSH

**ハンドル** (`ShutterHandle`):
- 48dp 高、全幅、中央にドラッグインジケータ
- `semantics { role = Role.Button; expandable = true; stateDescription = if (open) "開いています" else "閉じています" }`
- `onClick = onToggle`、`pointerInput { detectDragGestures { onDrag(verticalDrag > threshold) } }`

#### `SessionDetailPane` / `TerminalCard` / `SplitRow` / `StatusCards`
- 変更なし（既に独立 composable、`PhoneShutterLayout` から呼び出し）

#### `Theme.kt`
- シャッターハンドル用スタイル追加（retro/通常両対応）

#### `strings.xml` / `strings-ja.xml`
- 新規キー: `shutter_open`, `shutter_close`, `new_session_menu`, `drag_to_open`, `drag_to_close`
- 既存キー流用: `close_selected`, `new_android_shell`, `new_debian_proot`, `stop_all`, `linux_setup`, `storage`, `new_ssh`, `split`

### 5.4 タブレット/デスクトップレイアウト（現行完全維持）

`TabletDesktopLayout` として現行 `sideBySide` 分岐をそのまま抽出。**一切変更しない。**

### 5.5 エミュレーション戦略（実機設定変更なし）

1. **Compose Preview** で `smallestScreenWidthDp` オーバーライド不可のため、ローカル AVD 作成
2. **ローカル AVD 作成** (`.tools/platform-tools/adb` 使用):
   ```bash
   avdmanager create avd -n phone_test -k "system-images;android-36;default;arm64" -d "pixel" -c 512M
   # config.ini に hw.lcd.density=320, hw.lcd.width=1080, hw.lcd.height=2400, hw.smallestScreenWidthDp=393 等設定
   ```
3. **実機 TB710FU (API 36, タブレット)** でランドスケープ/分割確認（現行維持確認）、電話エミュレータでシャッター確認
4. **wm size/density 変更は実施しない**（設定復旧リスク回避）。AVD 専用で検証。

### 5.6 安全不変条件

| 項目 | 条件 |
|---|---|
| クラッシュ | シャッター状態 `rememberSaveable` で回転復帰、チップ選択 null 安全 |
| メモリ | `LazyRow`/`LazyColumn` でビューホルダリサイクル、大きな状態保持なし |
| アクセシビリティ | ハンドル `role=Button expandable`、チップ `selected` 状態、TalkBack で開閉操作可能 |
| JA/EN | 新規文字列両言語、`StringsParityTest` PASS |
| 回転 | 電話縦↔横でシャッター維持、セッション選択保持 (`rememberSaveable`) |

### 5.7 単体/統合テスト

- `PhoneShutterLayoutTest.kt` (Compose UI Test): 閉→開→操作ボタン→ターミナル詳細常時表示、チップ選択で開かない
- 既存レイアウトテストでタブレット分岐回帰なし確認

---

## 6. Foreground Service + 単一 `PARTIAL_WAKE_LOCK`（セッション存在時のみ）

### 6.1 現状分析

| アプリ | `TerminalService` | FGS タイプ | Wake Lock |
|---|---|---|---|
| app-full (targetSdk 28) | `service/TerminalService.kt` | 従来型 (`FOREGROUND_SERVICE`) | **なし** |
| app-modern | `service/TerminalService.kt` | `specialUse` (`FOREGROUND_SERVICE_SPECIAL_USE`) | **なし** |
| app-remote | `service/TerminalService.kt` | `specialUse` | **なし** |

- 全サービスで `onCreate` → `startForegroundCompat()` → セッション監視で空になったら `stopForegroundCompat()` + `stopSelf()`
- `PowerManager.PARTIAL_WAKE_LOCK` 取得コード**一切なし**
- CPU スリープ時 PTY リーダーがブロックされ、出力停止・入力ドロップ・セッション見かけ上フリーズの原因

### 6.2 設計方針

**単一非参照カウント `PARTIAL_WAKE_LOCK`** を `TerminalService` ライフサイクルに連動：
- **取得**: 最初のセッション作成時（`sessions` が空→非空になった瞬間）
- **解放**: 最後のセッション終了時（`sessions` が非空→空になった瞬間）および `onDestroy()`
- **マニフェスト**: 全 3 アプリの `AndroidManifest.xml` に `<uses-permission android:name="android.permission.WAKE_LOCK" />` 追加
- **通知/ユーザージェスチャー挙動**: 現行 FGS 通知（開く/すべて停止）維持、変更なし
- **免責**: force-stop / OEM ポリシー / Doze メンテナンスウィンドウ外での免責は**約束しない**（明記）

### 6.3 具体的ファイルレベル手順

#### 共通: `core/session-core` に WakeLock ヘルパー追加（最小限）

**新規 `core/session-core/src/main/java/dev/studiorizi/mterm/core/session_core/WakeLockManager.kt`**:
```kotlin
package dev.studiorizi.mterm.core.session_core

import android.content.Context
import android.os.PowerManager
import androidx.annotation.RequiresPermission

/**
 * 非参照カウント PARTIAL_WAKE_LOCK 単一インスタンス管理。
 * セッション存在中のみ保持。スレッドセーフ。
 */
class WakeLockManager(private val context: Context) {
    private val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val wakeLock: PowerManager.WakeLock = pm.newWakeLock(
        PowerManager.PARTIAL_WAKE_LOCK,
        "mterm:terminal_sessions"
    ).apply { isReferenceCounted = false }

    private var held = false
    private val lock = Any()

    @RequiresPermission(android.Manifest.permission.WAKE_LOCK)
    fun acquireIfNeeded(sessionCount: Int) {
        synchronized(lock) {
            if (sessionCount > 0 && !held) {
                wakeLock.acquire()
                held = true
            }
        }
    }

    @RequiresPermission(android.Manifest.permission.WAKE_LOCK)
    fun releaseIfEmpty(sessionCount: Int) {
        synchronized(lock) {
            if (sessionCount == 0 && held) {
                wakeLock.release()
                held = false
            }
        }
    }

    @RequiresPermission(android.Manifest.permission.WAKE_LOCK)
    fun forceRelease() {
        synchronized(lock) {
            if (held) {
                wakeLock.release()
                held = false
            }
        }
    }

    fun isHeld(): Boolean = synchronized(lock) { held }
}
```

#### `app-full` `TerminalService.kt`

1. `AndroidManifest.xml` に `<uses-permission android:name="android.permission.WAKE_LOCK" />` 追加
2. `TerminalService` に `WakeLockManager` フィールド追加、`onCreate` で初期化
3. `onCreate` の `host.sessions.collectLatest` 内で `wakeLockManager.acquireIfNeeded(sessions.size)` / `releaseIfEmpty(sessions.size)` 呼び出し
4. `onDestroy` で `wakeLockManager.forceRelease()`
5. `ACTION_STOP_ALL` 受信時も `host.stopAll()` 後、コレクタが空検知して自動解放

#### `app-modern` / `app-remote` `TerminalService.kt`

- 同様に `WakeLockManager` 導入（`core/session-core` 共有なので同一コード）
- `AndroidManifest.xml` に `WAKE_LOCK` 追加
- `specialUse` FGS タイプ維持、通知挙動維持

#### `core/session-core/build.gradle.kts`
- 既存依存で足りる場合は追加不要（`androidx.core:core-ktx` 等確認）

### 6.4 安全不変条件

| 項目 | 条件 |
|---|---|
| クラッシュ | `WakeLockManager` 操作は `synchronized`、例外時も `held` フラグ整合、`forceRelease` 冪等 |
| メモリ | `WakeLock` 単一インスタンス、リークなし（`onDestroy` で確実解放） |
| バッテリー | セッションなし時即座解放、不要な wake-lock 保持ゼロ |
| 権限 | `WAKE_LOCK` マニフェスト宣言、実行時許可不要（normal permission） |
| OEM/Doze | **耐性を約束しない**。ドキュメント・通知文言に明記 |
| 通知 | 現行 `buildNotification` 維持、ユーザー「開く/すべて停止」動作不変 |

### 6.5 単体テスト

- `WakeLockManagerTest.kt` (Robolectric): `acquireIfNeeded(1)` → `isHeld=true`, `releaseIfEmpty(0)` → `isHeld=false`, 重複 acquire 無害、forceRelease 冪等

---

## 共通: JA/EN 完全性・テスト・リリース手順

### JA/EN 文字列完全性

- **新規キーすべて** `values/strings.xml` と `values-ja/strings.xml` に同時追加
- `StringsParityTest` 既存で自動検証（`./gradlew testDebugUnitTest` で実行）
- 追加予定キー一覧:
  - 要件 3: `keyboard`, `tap_terminal_hint` (削除)
  - 要件 4: `storage_guide_url`, `open_storage_guide`
  - 要件 5: `shutter_open`, `shutter_close`, `new_session_menu`, `drag_to_open`, `drag_to_close`
  - 要件 6: 通知文言追加なし（既存維持）

### 単体テスト追加まとめ

| テストファイル | 対象 | 種別 |
|---|---|---|
| `TerminalScrollbarMathTest.kt` | スクロールバー数学 | 純粋 JVM |
| `TerminalImeDiffTest.kt` | IME diff/合成状態 | 純粋 JVM |
| `WakeLockManagerTest.kt` | Wake lock 取得/解放 | Robolectric |
| `PhoneShutterLayoutTest.kt` | シャッター UI 遷移 | Compose UI Test |
| 既存 `StringsParityTest` | JA/EN キー一致 | 純粋 JVM |

### ADB 実機テスト（TB710FU API 36）

**環境**: `.tools/platform-tools/adb` 使用、JDK/SDK 未導入のため `./gradlew` はローカル実行不可（CI または別環境でビルド）。計画書では **手順のみ記載**、実行は別フェーズ。

```bash
# 1. ビルド（別環境で assembleDebug）
# 2. インストール
./.tools/platform-tools/adb install -r app-full/build/outputs/apk/debug/app-full-debug.apk

# 3. 要件 1: スクロールバー表示・ドラッグ・フリング・自動追従
#    - 長出力コマンド実行 (yes | head -500) → スクロールバー表示確認
#    - サムドラッグで任意位置ジャンプ
#    - 新規出力で自動追従（stick-to-bottom）

# 4. 要件 2: 日本語 IME 全角/半角/変換/候補/ペースト
#    - Gboard で「てすと」→変換→確定 → PTY に "test" 到達確認
#    - 全角「テスト」確定 → "テスト" 到達
#    - 長文ペースト (1000 字) → 重複なし・全文字到達
#    - ハードウェアキーボード (Ctrl+C, 矢印, Tab) 即時動作

# 5. 要件 3: ヒント非表示・TerminalCardヘッダーキーボードボタン
#    - 最後行が隠れないこと
#    - TerminalCardヘッダー「キーボード」タップで IME 表示

# 6. 要件 4: ストレージガイドリンク
#    - StorageScreen からリンクタップ → ブラウザ起動 → 正しい言語表示

# 7. 要件 5: 電話シャッター (AVD で検証、実機はタブレットのため分割確認のみ)
#    - AVD phone (sw<600) でシャッター開閉・チップ選択で開かない・操作ボタン・ターミナル詳細常時表示
#    - TB710FU landscape → 2 ペイン分割・チップ水平スクロール・詳細追従（現行維持）

# 8. 要件 6: Wake lock
#    - セッション作成 → `adb shell dumpsys power | grep PARTIAL_WAKE_LOCK` で保持確認
#    - 全停止 → 解放確認
#    - 画面オフ 5 分放置 → セッション継続・出力継続（Doze 除外確認はベストエフォート）
```

### リリース手順 (v1.4.0 / versionCode 10400)

1. **ブランチ切り**: `release/v1.4.0`
2. **バージョン更新**: **全 3 アプリの `apps/*/build.gradle.kts`** で `versionName = "1.4.0"`, `versionCode = 10400` 同期更新
3. **CHANGELOG.md** 更新（6 要件すべて記載、breaking changes なし）
4. **全テスト実行**: `./gradlew testDebugUnitTest assembleDebug` (3 app) → 新規 tests + 既存 PASS
5. **実機検証**: TB710FU (API 36) + AVD phone (API 36) で上記 ADB テスト全項目 PASS
6. **ストレージガイド デプロイ**: `studio-rizi` リポで 4 言語 HTML デプロイ、URL 確定
7. **APK 署名・配布**: 既存フロー（GitHub Release / 内部配布）
8. **タグ打ち**: `git tag -a v1.4.0 -m "v1.4.0 (10400)" && git push origin v1.4.0`

### Web サイト検証・デプロイ (studio-rizi)

1. `studio-rizi` リポで `index.html` + 4 言語 HTML 作成・コミット
2. GitHub Pages 有効化（`main` ブランチ `/docs` またはルート）
3. デプロイ後 URL 確認: `https://studio-rizi.github.io/storage-guide/`
4. `hreflang` / `lang` 属性 / 構造化データ で SEO・多言語正常化
5. アプリ側 `storage_guide_url` を確定 URL に更新、再ビルド
6. リンク切れ・404・言語誤判定なしを手動確認

---

## ファイル変更サマリー（最小セット）

| ファイル | 変更種別 | 要件 |
|---|---|---|
| `app-full/src/main/java/.../ui/TerminalView.kt` | 修正 | 1, 2 |
| `app-full/src/main/java/.../ui/TerminalCard.kt` | 修正 | 1, 3 |
| `app-full/src/main/java/.../ui/PhoneShutterLayout.kt` | **新規** | 5 |
| `app-full/src/main/java/.../ui/StorageScreen.kt` | 修正 (ガイドリンク) | 4 |
| `app-full/src/main/java/.../MainActivity.kt` | 修正 (`MTermRoot` 分岐) | 5 |
| `app-full/src/main/res/values/strings.xml` | 修正 | 3, 4, 5 |
| `app-full/src/main/res/values-ja/strings.xml` | 修正 | 3, 4, 5 |
| `app-full/src/main/AndroidManifest.xml` | 修正 (`WAKE_LOCK`) | 6 |
| `core/session-core/src/main/.../WakeLockManager.kt` | **新規** | 6 |
| `app-full/src/main/java/.../service/TerminalService.kt` | 修正 (wake lock 連動) | 6 |
| `app-modern/src/main/AndroidManifest.xml` | 修正 (`WAKE_LOCK`) | 6 |
| `app-modern/src/main/java/.../service/TerminalService.kt` | 修正 (wake lock 連動) | 6 |
| `app-remote/src/main/AndroidManifest.xml` | 修正 (`WAKE_LOCK`) | 6 |
| `app-remote/src/main/java/.../service/TerminalService.kt` | 修正 (wake lock 連動) | 6 |
| `app-full/src/test/.../TerminalScrollbarMathTest.kt` | **新規** | 1 |
| `app-full/src/test/.../TerminalImeDiffTest.kt` | **新規** | 2 |
| `core/session-core/src/test/.../WakeLockManagerTest.kt` | **新規** | 6 |
| `app-full/src/androidTest/.../PhoneShutterLayoutTest.kt` | **新規** | 5 |
| `studio-rizi/{index.html,ja/,en/,zh/,pt/,assets/}` | **新規** (別リポ) | 4 |
| `apps/app-full/build.gradle.kts` | 修正 (version) | リリース |
| `apps/app-modern/build.gradle.kts` | 修正 (version) | リリース |
| `apps/app-remote/build.gradle.kts` | 修正 (version) | リリース |

---

## リスク・未解決事項・対策

| リスク | 影響 | 対策 |
|---|---|---|
| `BasicTextField` 1dp でフォーカス失敗 | IME 出ない | `focusRequester.requestFocus()` + ターミナル面タップで再要求、失敗時リトライ |
| 合成中テキスト判定漏れ (Samsung/ATOK 等) | 未確定文字送信 | `TextFieldValue.composition != null` 判定は標準 API、主要 IME 対応。例外的に `composition.text.isEmpty() && composition.selection.start == composition.selection.end` も合成中扱いに拡張 |
| シャッター ドラッグ誤検知 (スクロールと競合) | 意図せぬ開閉 | ハンドル領域限定 (48dp 高、全幅)、`detectDragGestures` の垂直閾値 16dp 以上でのみ反応 |
| Wake lock 取得漏れ (プロセス死→再生成) | スリープでフリーズ | `TerminalService.onCreate` で `host.sessions.value.size` チェックし既存セッションあれば即 `acquireIfNeeded` |
| OEM 電池最適化で FGS+WakeLock 両方殺される | セッション断 | **免責明記**。ユーザーに「電池最適化除外設定」案内（既存 `DiagnosticsScreen` のバッテリー行で誘導済み） |
| `studio-rizi` デプロイ遅延 | アプリリンク 404 | 先にガイド作成・デプロイ・URL 確定 → アプリビルド順序厳守 |
| JDK/SDK 未導入でローカルビルド不可 | 検証遅延 | CI (GitHub Actions) または別マシンでビルド、ADB 実機テストのみローカル実行 |

---

## 完了の定義

1. **要件 1**: `TerminalView` で右端常時スクロールバー表示、ドラッグ/タップ/フリングで任意位置ジャンプ、新規出力で自動追従、既存テスト + `TerminalScrollbarMathTest` PASS
2. **要件 2**: Gboard/システム IME で全角/半角/変換/候補/手書き/音声/ペーストすべて正常、合成中 PTY 到達なし、ハードウェアキー即時動作、既存テスト + `TerminalImeDiffTest` PASS
3. **要件 3**: 下部ヒント完全消失、TerminalCard ヘッダーにキーボードボタン（TalkBack 対応）、最後行常時可視、`StringsParityTest` PASS
4. **要件 4**: `studio-rizi` で 4 言語静的 HTML デプロイ済み、内容コードと完全一致、アプリからリンク到達、W3C valid
5. **要件 5**: 電話 (sw<600 縦横) でシャッター開閉・チップ選択で開かない・操作・ターミナル詳細常時表示、タブレット現行維持、Compose UI Test PASS
6. **要件 6**: 3 アプリすべてでセッション存在中のみ `PARTIAL_WAKE_LOCK` 保持、空で即解放、`WAKE_LOCK` マニフェスト、免責明記、Robolectric テスト PASS

**全項目 PASS かつ `./gradlew testDebugUnitTest assembleDebug` (3 app) 成功で v1.4.0/10400 リリース可。**

---

**以上**