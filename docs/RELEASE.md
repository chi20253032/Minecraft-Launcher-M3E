# リリース手順

## いちばん簡単な方法

`gradle.properties` の `appVersion` を上げて `main` にマージするだけで、Release ワークフローがタグ `v<バージョン>` とリリースを自動で作る (そのタグがまだない場合)。

## 普通のリリース

1. `main` に変更がマージされ、CI (Build) が緑であることを確認する。
2. バージョンを上げてタグを付ける:

   ```bash
   scripts/bump-version.sh 1.1.0
   git push && git push origin v1.1.0
   ```

3. タグの push で `Release` ワークフローが動き、3 OS のインストーラ (Windows は M3E 製セットアップ exe、dmg / deb) とポータブル版 zip を作って GitHub Release に載せる。
4. ランチャーの自動アップデート (設定 > アップデート) は、最新の Release から自分の OS 向けのファイルを取ってくる。

## ベータ版

`scripts/bump-version.sh 1.2.0-beta.1` のように `-` 付きのバージョンにすると、Release は **pre-release** になる。
設定で「ベータ版のアップデートも受け取る」をオンにした人だけに届く。インストーラの版番号は `-` より前 (1.2.0) が使われる。

## ポータブル版

Release / CI の `portable-*.zip` を展開すると、中に `portable.txt` が入っている。
このファイルがあると、データ (ログイン情報・インスタンス) は OS のユーザーフォルダではなく、展開したフォルダの `data/` に保存される。
USB メモリなどに入れて持ち運べる。ポータブル版はインストーラで上書き更新せず、新しい zip をダウンロードして入れ替える。

## タグを付けられないとき

GitHub の Web 画面 > Releases > Draft a new release から、タグ名 (`v1.1.0`) を入力して公開しても同じワークフローが動く。

## コード署名 (未対応)

Windows の SmartScreen と macOS の Gatekeeper の警告をなくすには、有料の証明書が必要なため、今は行っていない。

- **Windows**: コード署名証明書 (OV/EV、年 2〜5 万円ほど) または Azure Trusted Signing (月額制)。`signtool` でセットアップ exe と M3E Launcher.exe に署名する。
- **macOS**: Apple Developer Program (年 99 USD)。`compose.desktop.nativeDistributions.macOS.signing` と `notarization` を設定し、Developer ID で署名して公証を受ける。
- 署名用の秘密鍵は GitHub Actions の Secrets に入れ、リポジトリには絶対に入れない。

署名なしで起動する方法: Windows は「詳細情報 > 実行」、macOS は Finder でアプリを右クリック > 開く。

## 差分アップデートと M3E セットアップ (1.2.0〜)

- **Windows のインストーラ**: `M3ELauncher-<ver>-setup.exe`。`packaging/windows/SetupStub.cs` (CI で csc がビルド) にアプリの zip を連結したもの。起動すると一時フォルダに展開して `M3E Launcher.exe --setup` を実行し、Compose (M3E) のセットアップ画面を出す。インストール先は既定で `%LOCALAPPDATA%\Programs\M3E Launcher` (管理者権限不要)。「インストールされているアプリ」から `--uninstall` で削除できる。
- **差分アップデート**: アップデーターはリリースの `*-portable-<os>.zip` の中央ディレクトリを HTTP Range で読み、CRC-32 が違うファイルだけを取得する。Windows では終了後に非表示の PowerShell が入れ替えて再起動、macOS / Linux はその場で入れ替えて再起動する。書き込めない場所 (旧 MSI、システムの .deb) のときだけインストーラを使う。
- **ファイル選択**: LWJGL の nativefiledialog で、Windows はエクスプローラーと同じ新しいダイアログ (IFileDialog)、macOS は NSOpenPanel、Linux は GTK を使う。使えない環境では AWT/Swing に戻る。

## 旧形式の配布終了 (1.3.0〜)

MSI / dmg / deb は配布しない。Windows は `*-setup.exe`、macOS / Linux は `*-installer-<os>.zip` (展開して起動するとセットアップ画面が出る)、ほかにポータブル版 zip。旧形式のまま起動したコピーは移行画面を出す。設定画面のバージョン横に「新形式 / 旧形式 / ポータブル版」を表示する。
