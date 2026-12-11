# M3E Launcher

Kotlin Multiplatform と Compose Multiplatform で作った、**Material 3 Expressive** の UI を持つ Minecraft: Java Edition ランチャーです。

- Microsoft アカウントの正規 OAuth フロー (MSA → Xbox Live → XSTS → Minecraft Services) と、ゲーム所有確認 (entitlements)
  - Azure アプリを用意できない人向けに、同意したうえで使える「互換ログイン」もあります (Switch 版のクライアント ID を使用。Microsoft の非公認。詳しくは docs/SETUP.md)
- Mojang 公式の配布元から本体・ライブラリ・アセット・Java ランタイムを取得 (SHA-1 で検証)
- Fabric / Quilt / Forge / NeoForge
- Modrinth / CurseForge での検索・依存関係の自動解決・更新チェック・有効/無効の切り替え
- Modpack: `.mrpack` と CurseForge zip の読み込み、`.mrpack` の書き出し
- 他ランチャーからの引き継ぎ: 公式ランチャー / Prism Launcher / MultiMC / CurseForge App / Modrinth App / ATLauncher / GDLauncher
- 日本語 / English の切り替え、GitHub Releases を使ったアプリの自動アップデート

**初めての方は [docs/SETUP.md](docs/SETUP.md) を見てください** (Azure の登録手順、Mojang への申請、動作確認の手順)。

## 必要なもの

| 項目 | 内容 |
|---|---|
| JDK | 21 (ビルド用。ゲーム用の Java はランチャーが自動で取得します) |
| Azure アプリ | Entra ID に「個人の Microsoft アカウント」向けのアプリを登録し、**パブリック クライアント フローを許可**します。そのうえで Mojang の [Minecraft API 利用申請](https://aka.ms/mce-reviewappid) を通してください。承認前は `login_with_xbox` が 403 を返します |
| CurseForge API キー | CurseForge の機能を使う場合に [console.curseforge.com](https://console.curseforge.com/) で発行します |

クライアント ID と API キーはアプリの「設定」画面で入力します。環境変数 `M3E_MSA_CLIENT_ID` と `CURSEFORGE_API_KEY` を使うこともできます。どちらもソースコードには含めないでください。

## ビルドと実行

```bash
./gradlew :composeApp:run                              # 起動
./gradlew :composeApp:desktopTest                      # テスト
./gradlew :composeApp:packageDistributionForCurrentOS  # インストーラ (msi / dmg / deb) を作成
```

リリース: `v1.2.3` のようなタグを push すると、`.github/workflows/release.yml` が3つの OS のインストーラを GitHub Release に公開します。アプリのバージョンは `gradle.properties` の `appVersion` (リリース時はタグ) で決まります。

翻訳: コード中の日本語がキーになっています (`tr("…{0}…", 値)`)。英語は `commonMain/.../i18n/En.kt` にあります。日本語の文字列を追加したら En.kt に英語を追加してください。漏れがあるとテスト (`FeaturesTest.englishCoversAllKeys`) が失敗します。

画面のスクリーンショット: `M3E_SCREENSHOT_DIR=/path ./gradlew :composeApp:desktopTest --tests '*ScreenshotTest*'`

## 構成

```
composeApp/src/
  commonMain/  model (データモデル), api (MS認証, Mojang, Modrinth, CurseForge, ローダー情報), ui/theme (M3E テーマ)
  desktopMain/ core (保存, ダウンロード, インストール, 起動, Mod, Modpack, 引き継ぎ), ui (画面), AppState
  desktopTest/ 単体テスト
```

データは OS ごとのアプリデータ領域 (`%APPDATA%/M3ELauncher`、`~/Library/Application Support/M3ELauncher`、`~/.local/share/M3ELauncher`) に保存します。`M3E_LAUNCHER_HOME` で場所を変更できます。

## セキュリティと規約について

- ログイン情報 (トークン) は OS の保存領域に保存します: macOS はキーチェーン、Linux は Secret Service (`secret-tool`)、Windows は DPAPI で暗号化したファイル。どれも使えない場合だけ、所有者だけが読めるファイルに保存します。保存先は設定画面で確認できます。
- 他のランチャーからは、ログイン情報 (`launcher_accounts.json` など) を引き継ぎません。
- 作者がサードパーティ配布を許可していない CurseForge の Mod は自動でダウンロードせず、ブラウザで配布ページを開きます。
- Minecraft は Mojang Studios / Microsoft の商標です。本プロジェクトは非公式であり、Mojang・Microsoft とは関係ありません。
