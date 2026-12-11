# Minecraft Launcher M3E — 開発計画

Kotlin Multiplatform + Compose Multiplatform で作る、Material 3 Expressive (M3E) UI の Minecraft: Java Edition ランチャー。

## 1. 目標と前提

| 項目 | 内容 |
|---|---|
| 対象 | Minecraft: Java Edition (Vanilla / Fabric / Quilt / Forge / NeoForge) |
| 対応OS | Windows / macOS / Linux (Compose Desktop)。共通ロジックは `commonMain` に置き、将来のモバイル展開にも備える |
| 認証 | Microsoft アカウントの正規 OAuth フロー → Xbox Live → XSTS → Minecraft Services。**ゲーム所有確認 (entitlements) を必須**にし、未所有ならプレイ不可 |
| 配布元 | Mojang 公式 (piston-meta / resources.download.minecraft.net) からのみダウンロード。クラックや非公式配布物は扱わない |
| Mod | CurseForge API v1 (公式APIキー必須) / Modrinth API v2 |
| 引き継ぎ | 公式ランチャー / Prism Launcher / MultiMC / CurseForge App / Modrinth App / ATLauncher / GDLauncher |

## 2. 技術スタック

- **言語/ビルド**: Kotlin 2.x, Gradle (Kotlin DSL) + Version Catalog
- **UI**: Compose Multiplatform + `material3` (Expressive API: `MaterialExpressiveTheme`, `MotionScheme.expressive()`, `ButtonGroup`, `LoadingIndicator`, `FloatingToolbar`, 新シェイプ)
- **ナビゲーション**: Navigation Compose (KMP版)
- **DI**: Koin
- **HTTP**: Ktor Client (CIO / OkHttp エンジン) + kotlinx.serialization
- **非同期**: kotlinx.coroutines / Flow
- **永続化**: SQLDelight (インスタンス・Mod情報) + DataStore/JSON (設定)
- **秘匿情報**: OS のキーストア (Windows Credential Manager / macOS Keychain / libsecret) に refresh token を保存
- **その他**: Okio (ファイル), kotlinx-datetime, Kermit (ログ), Coil 3 (画像)
- **テスト**: kotlin.test, Ktor MockEngine, Compose UI Test

## 3. モジュール構成

```
:composeApp            Compose UI (Desktop エントリポイント)
:core:model            共通データモデル
:core:network          Ktor クライアント・リトライ・レート制限
:core:storage          SQLDelight / 設定 / ファイルパス
:core:designsystem     M3E テーマ・共通コンポーネント
:feature:auth          Microsoft / Xbox / Minecraft 認証
:feature:game          バージョン取得・ダウンロード・起動
:feature:loader        Fabric / Quilt / Forge / NeoForge インストーラ
:feature:mods          CurseForge / Modrinth 検索・導入・更新
:feature:modpack       .mrpack / CurseForge zip の導入・書き出し
:feature:importer      他ランチャーからの引き継ぎ
:feature:java          Java ランタイム管理 (Mojang提供 JRE / Adoptium)
```

## 4. 機能ごとの設計

### 4.1 Microsoft アカウント認証 (正規フロー)
1. Azure (Entra ID) にアプリを登録し、**Minecraft API 利用申請** (Mojang の審査フォーム) を通す。※ 審査通過前の Client ID では `api.minecraftservices.com` が 403 を返す
2. **Device Code Flow** (`/consumers/oauth2/v2.0/devicecode`, scope `XboxLive.signin offline_access`) を基本に。ブラウザ+ループバックの Auth Code + PKCE も選択可
3. Xbox Live `user.auth.xboxlive.com/user/authenticate` → XSTS `xsts.auth.xboxlive.com/xsts/authorize`
4. `api.minecraftservices.com/authentication/login_with_xbox` で Minecraft アクセストークン取得
5. `/entitlements/mcstore` で所有確認 → `/minecraft/profile` で UUID・名前・スキン取得
6. XSTS エラー (2148916233: Xbox アカウントなし, 2148916238: 未成年 等) を日本語で案内
7. 複数アカウント切替、refresh token による自動更新

### 4.2 ゲームのインストールと起動
- `piston-meta.mojang.com/mc/game/version_manifest_v2.json` からバージョン一覧
- version JSON → client.jar / libraries (OS ルール評価・natives 展開) / asset index / assets を SHA-1 検証付きで並列DL (同時数制限、レジューム)
- Java: version JSON の `javaVersion` に合わせて Mojang 提供ランタイムを自動取得
- 起動引数を組み立て (`${auth_access_token}` 等の置換, JVM 引数, メモリ設定, 解像度)
- プロセス監視、ログ表示 (log4j XML をパース)、クラッシュレポート検出

### 4.3 Mod ローダー
- Fabric / Quilt: meta API から profile JSON を取得し継承マージ
- Forge / NeoForge: 公式インストーラ jar を取得して processors をヘッドレス実行

### 4.4 Mod 導入 (CurseForge / Modrinth)
- 共通インターフェース `ModProvider` (search / getVersions / getDependencies / download)
- フィルタ: MC バージョン・ローダー・カテゴリ・並び順
- 依存関係の自動解決、競合 (incompatible) 警告
- ハッシュ (Modrinth: SHA-1/512, CurseForge: fingerprint=Murmur2) で既存 jar を照合し更新チェック
- CurseForge で「サードパーティ配布不可」の Mod はブラウザで手動DLへ誘導 (規約順守)
- Mod の有効/無効 (`.disabled`)、リソースパック・シェーダー・データパックにも対応
- Modpack: `.mrpack` / CurseForge `manifest.json` zip のインポートと書き出し

### 4.5 他ランチャーからの引き継ぎ
| ランチャー | 読み取り対象 |
|---|---|
| 公式ランチャー | `launcher_profiles.json`, `.minecraft/` (saves, resourcepacks, options.txt) |
| Prism / MultiMC | `instances/*/instance.cfg`, `mmc-pack.json` |
| CurseForge App | `Instances/*/minecraftinstance.json` |
| Modrinth App | `app.db` (SQLite) / `profiles/*` |
| ATLauncher | `instances/*/instance.json` |
| GDLauncher | `instances/*/config.json` |

- 自動検出 → プレビュー (容量・Mod数) → コピー or シンボリックリンク選択 → 取り込み
- Mod はハッシュで CurseForge/Modrinth と照合し、更新管理可能な状態にする
- **アカウント情報 (トークン) は引き継がない**。再ログインを案内 (セキュリティ上)

## 5. UI (Material 3 Expressive)

- **テーマ**: `MaterialExpressiveTheme` + ダイナミックカラー風 (スキン/壁紙からシード色生成)、ライト/ダーク
- **画面構成**: NavigationRail (ホーム / インスタンス / Mod を探す / アカウント / 設定)
  - ホーム: 大きなヒーローカードと Expressive な「プレイ」ボタン、最近のインスタンス
  - インスタンス: カードグリッド、詳細 (Mod・ワールド・スクショ・ログ タブ)
  - Mod検索: 検索バー + フィルタ Chip + `ButtonGroup` で CurseForge/Modrinth 切替
  - ダウンロード: `LoadingIndicator` / `LinearWavyProgressIndicator` で進捗
  - 引き継ぎウィザード: ステップ形式
- **モーション**: `MotionScheme.expressive()` のスプリングアニメーション、shared element 遷移
- **国際化**: 日本語 / 英語 (Compose Resources)

## 6. マイルストーン

| # | 内容 | 完了条件 |
|---|---|---|
| M0 | プロジェクト雛形、CI (GitHub Actions: 3OS ビルド)、M3E テーマ | 空のウィンドウが3OSで起動 |
| M1 | Microsoft ログイン | 所有アカウントでプロフィール表示 |
| M2 | バニラのインストールと起動 | 最新リリース版でワールドに入れる |
| M3 | インスタンス管理 + Java 自動管理 | 複数バージョンを独立して起動 |
| M4 | Fabric/Quilt → Forge/NeoForge | 各ローダーで起動確認 |
| M5 | Modrinth 連携 | 検索・依存解決・更新・.mrpack |
| M6 | CurseForge 連携 | 同上 + Modpack zip |
| M7 | 他ランチャー引き継ぎ | 主要6ランチャーから取り込み |
| M8 | 仕上げ | i18n、エラーUI、自動アップデート、jpackage でインストーラ作成 |

## 7. 事前に必要なもの・リスク

- **Azure アプリ登録 + Minecraft API 利用申請** (審査に数日〜数週間)。M1 着手前に申請する
- **CurseForge API キー** (console.curseforge.com で申請)。ソースに直書きせずビルド時注入
- Modrinth API は User-Agent に連絡先付きのアプリ名を設定する必要あり
- Forge インストーラの仕様変更リスク → バージョンごとの統合テスト
- Mojang/Microsoft の EULA・ブランドガイドラインを順守 (名前やロゴの扱い)

## 8. 実装状況 (v1.0.0)

M0〜M8 の機能を一通り実装済み。計画から変えた点:

| 計画 | 実装 | 理由 |
|---|---|---|
| 機能ごとの Gradle マルチモジュール | `composeApp` の 1 モジュールをパッケージで分割 (`api` / `core` / `ui`) | 現状はデスクトップのみが対象のため。モバイル対応時に分割する |
| Koin / SQLDelight | 手書きの依存関係の組み立て (`AppState`) と JSON ファイル | 依存を減らすため。データ量が少ない |
| OS キーストアに refresh token を保存 | キーチェーン / Secret Service / DPAPI (使えなければ所有者のみのファイル) | v1.0 で対応 |
| Compose Resources で i18n | 日本語をキーにした `tr()` と英語テーブル (言語はその場で切り替え) | v1.0 で対応 |
| アプリの自動アップデート | GitHub Releases を確認し、OS ごとのインストーラを実行 | v1.0 で対応 |

未検証: 実際の Microsoft ログイン、Mojang・Modrinth・CurseForge・Forge のサーバーを使った通しの動作 (開発環境のネットワーク制限のため)。認証の流れはモックサーバー、Modpack・引き継ぎはテスト用のファイルで検証済み。
