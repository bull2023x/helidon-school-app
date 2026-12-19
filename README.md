
````md
# helidon-school-app

中学受験「英語入試・帰国生入試」情報アプリ。

Helidon + Render + GitHub Actions による、学校情報の半自動更新システムです。

---

# 概要

本システムは、以下を対象にした学校情報管理・公開アプリです。

```text
帰国生入試
英語入試
国際系中学校
````

主な機能は以下です。

```text
学校検索
学校一覧表示
学校情報監視
半自動更新
Render公開
Android App連携
JavaFX Desktop Editorによる手動編集
```

現在は、以下まで対応しています。

```text
約110校
GitHub Actions 自動巡回
archive 自動バックアップ
Render 自動デプロイ
Helidon API
Android App 連携
JavaFX Desktop Editor 連携
```

---

# 2027年度入試情報への更新（2026年11月）

対象は2027年4月入学（2026年秋〜2027年春の入試）です。
公式資料との照合結果は、110件中、日程・人数確認済み96件、一部確認11件、未確認3件です。
未確認は未公表という意味ではありません。学校全体・コース全体・他方式と共通の定員は、その範囲を記載しています。
学校リンク欄に確認した公式資料、表に資料確認日時・確認状況を表示します。

2026年11月25日の追加確認で、科目・試験科目特記は107件に公式出典を付けました。面接は78件、英語資格の出願条件・換算・加点・免除は37件を確認しています。未確認は「制度なし」を意味しません。かえつ有明は国内・海外、Honors/Advanced・Regularの違いを分けて記載しています。國學院久我山はPDF取得制限、金沢大附属は接続失敗により照合未了です。東大附属は帰国・英語専用区分を確定できていません。桐蔭学園のグローバル入試は公式予定版と明記しています。

- 正本：`data/schools-v2.json`
- 初回確認記録：`data/admissions-review-2027.json`
- PDF・画像まで含めた追加確認記録：`data/admissions-deep-review-2027.json`（全110件の確認項目・未確認項目・出典）
- 同梱フォールバック：`src/main/resources/data/schools-v2.json`（正本と同期）
- `lastRetrievedAt`は通信成功日時、`verifiedAt`と`fieldVerification`は公式資料の内容確認です。
- 見出しは「<2026年11月25日更新>」のように日まで表示します。最新の取得日時・内容確認日時を日本時間に換算して使うため、週次の収集成功後は公開時に日付も変わります。取得しただけでは内容確認済みにはならず、各行の資料確認日時は別に保持します。全件取得失敗の場合、取得日付を進めません。
- 各項目の出典年度を確認し、4月には翌年4月入学向けへ切り替えます。対象年度の確認がなければ表示を未確認にします。
- AI推薦にも、画面・APIと同じ年度確認済みデータを渡します。

```sh
python scripts/update_schools.py --input data/schools-v2.json --output data/schools-v2.json --pretty --refresh
python scripts/validate_admissions.py --sync
```

`--refresh`は取得日時を保存するオプションです。要確認の抽出候補は`--apply`を付けても反映しません。
手動確認後は、項目ごとに`fieldVerification`へ`admissionYear`・`sourceUrl`・`verifiedAt`を記録してください。
既存エディターからのアップロードでは、変更されていない項目の出典を保持し、変更された値の古い確認情報は引き継ぎません。

# 半自動更新とは

本アプリの学校データは、GitHub Actions によって毎週自動で巡回・更新されます。

対象の入学年度を明記した公式HTML・PDFから更新候補を抽出します。候補は入試区分・募集枠の照合が必要なため、抽出スコアだけでは自動上書きしません。

取得失敗時は確認済み情報を保持します。ただし、対象年度の公式出典がない項目は、画面とAPIで「未確認」と表示します。前年の日付を一年繰り上げる推計はしません。

更新に失敗した学校については、GitHub Actions の `Run updater` ログや `data/check-report.json` を確認し、必要に応じて手動で修正します。

つまり、本システムは：

```text
完全自動更新
```

ではなく、

```text
半自動監視 + 人手確認
```

を採用しています。

この方式により、学校サイトの SSL 不備、URL 変更、ページ構成変更、PDF 化、Cloudflare などが起きても、更新できる学校は止めずに反映しつつ、問題のある学校だけを個別に確認できます。

---

# システム構成

```text
GitHub Actions
    ↓
Python巡回
requests + BeautifulSoup
    ↓
schools-v2.json 更新
    ↓
archive バックアップ
    ↓
GitHub commit
    ↓
Render Auto Deploy
    ↓
Helidon API
    ↓
Web / Android App / JavaFX Desktop Editor
```

---

# リポジトリ構成

```text
.
├── .github/workflows/
│   └── update-schools.yml
├── archive/
│   └── schools-v2-YYYYMMDD-HHMMSS.json
├── data/
│   ├── schools-v2.json
│   └── check-report.json
├── scripts/
│   └── update_schools.py
├── src/
│   └── main/
│       └── java/
├── Dockerfile
├── pom.xml
├── requirements.txt
└── README.md
```

---

# JSON管理

## 正本JSON

このリポジトリにおける学校データの正本は、次のファイルです。

```text
data/schools-v2.json
```

Render 側も、この JSON を元に学校情報 API を提供します。

---

# 自動バックアップ

GitHub Actions 実行時に、更新前後のデータを `archive/` に保存します。

例：

```text
archive/schools-v2-20260526-120049.json
archive/schools-v2-20260629-020400.json
archive/schools-v2-20260706-013306.json
```

---

# GitHub Actions

## Workflow

```text
.github/workflows/update-schools.yml
```

## 実行タイミング

毎週：

```text
月曜 AM3:17 JST（主実行）／月曜 AM9:47 JST（予備実行）
```

に自動実行します。

## GitHub Actions がやること

```text
学校URL巡回
HTML取得
タイトル解析
check-report.json 生成
archive バックアップ
data/schools-v2.json 更新
GitHub commit
Render 自動デプロイ
```

---

# Python 更新スクリプト

## スクリプト

```text
scripts/update_schools.py
```

## requirements.txt

```text
requests
beautifulsoup4
```

## 文字化け対策

学校サイトごとに文字コードが異なるため、以下のような文字化け対策を実装しています。

```python
response.encoding = response.apparent_encoding
```

---

# check-report.json

生成場所：

```text
data/check-report.json
```

このファイルには、各学校ページの巡回結果やエラー情報が出力されます。

---

# エラー分類

## SSL_ERROR

学校サイト側の SSL 設定に問題がある場合です。

多くの場合、アプリ側の問題ではありません。

急ぎでなければ放置しても構いません。

---

## MISSING_URL

`infoLink` が未設定です。

必要に応じて `data/schools-v2.json` の該当学校に URL を追加します。

---

## UNKNOWN_ERROR

要確認です。

学校サイトの構造変更、URL 変更、PDF 化、アクセス制限などの可能性があります。

---

# 毎週の確認手順

## 1. GitHub Actions を確認

```text
GitHub
↓
Actions
↓
Update schools JSON
```

## 2. Success を確認

緑の `Success` なら、workflow は正常終了しています。

## 3. Run updater を確認

以下のようなエラーがないか確認します。

```text
SSL_ERROR
MISSING_URL
UNKNOWN_ERROR
```

## 4. 必要な学校だけ修正

必要に応じて、以下を修正します。

```text
data/schools-v2.json
```

## 5. Commit

GitHub GUI またはローカル Git で commit / push します。

---

# Render

## 管理者用の閲覧統計（2026-11-26追加）

学校一覧 `/schools-v2-table` の右上で「今日・今月・累計」の閲覧回数を公開表示します。ページの取得時に加算・再集計し、日本時間で表示します。DB障害時は0回とせず、表示できない旨を案内します。管理画面 `/admin/analytics` も引き続き使用できます。
集計APIは専用の管理者キーが必要です。管理者キーはURL・GitHub・チャットに貼らないでください。

RenderのEnvironmentに次の２つを設定します。

| 環境変数 | 値 |
| --- | --- |
| `ANALYTICS_DATABASE_URL` | 永続PostgreSQLの接続URL（`postgresql://ユーザー:パスワード@ホスト/DB名`形式） |
| `ANALYTICS_ADMIN_TOKEN` | 推測困難な24文字以上の専用キー。例：手元で `openssl rand -hex 24` で生成 |

`DATABASE_URL`（Neon CLIが出力する標準名）も使用できます。両方指定した場合は `ANALYTICS_DATABASE_URL` を優先します。接続には既存のPostgreSQL JDBCドライバーを使用し、外部DBには証明書を検証したTLSで接続します。

Neon CLIで設定する場合は `neon deploy` で取得した `.env.local` の `DATABASE_URL` を、Renderの秘密の環境変数に登録します。環境ファイルはGit管理対象外です。Node.js 22以上とMavenがある環境では `npm run build` でJavaの `mvn verify` を実行できます（macOSではインストール済みJDK 21を自動検出）。

追加費用を避ける場合は、Neonの**Freeプラン**のPostgreSQLを使えます。
公式料金：<https://neon.com/pricing>（2026-11-26確認時点、月額$0、期限なし、カード不要、無料枠に上限あり）。
有料プランへの変更やカードの登録は、この機能には必要ありません。
Neonのアカウント作成・Freeプロジェクト作成後、Connectから接続URLをコピーし、Renderの秘密の環境変数に登録します。
外部DBには証明書・ホスト名を検証するTLSで接続します。

設定後に再デプロイすると計測を開始します。**DBが未設定・接続不可の場合は0回と表示せず、未設定・接続エラーを表示します。**
学校一覧はDB障害中も表示を優先しますが、その間の閲覧は記録できない場合があります。
データは外部DBにあるので、Renderの再起動・スリープ・再デプロイ後も残ります。
学校データのJSON再読込では統計テーブルを削除しません。

数える対象は `/schools-v2-table` のGET取得のみです。再読み込み・自動アクセスを含む**閲覧回数であり訪問人数ではありません**。
HEAD、プリフェッチ、管理画面、API、一覧内の検索・並べ替えは加算しません。
日付は日本時間です。記録開始前の閲覧をさかのぼって復元することはできません。
統計用DBには日付・回数・記録開始日時のみを保存し、IP・訪問者ID・検索内容を保存しません。

管理画面では専用キーを入力して「集計を表示」を押します。キーはページのメモリ内だけに保持します。
自動更新せず「最新の集計に更新」を押したときに取得するため、不要なDB呼び出しを抑えます。

PostgreSQLの実テストは `TEST_ANALYTICS_DATABASE_URL` をテスト専用DBに設定して `mvn verify` で実行します。
GitHub Actionsでも専用のPostgreSQLサービスで同時更新・再接続を検証します。

## Auto Deploy

Render は GitHub の main branch への push を検知して、自動デプロイします。

```text
Auto Deploy = On Commit
```

GitHub Actions または手動 push によって `data/schools-v2.json` が更新されると、Render 側も再デプロイされます。

---

# Render 構成

## Dockerfile

Dockerfile では、以下のように `data/` をコンテナへコピーします。

```dockerfile
COPY data ./data
```

## なぜ必要か

Helidon アプリは Render 上で次の external JSON を優先的に読み込みます。

```text
/helidon/data/schools-v2.json
```

そのため、Docker image 内に `data/schools-v2.json` が含まれている必要があります。

---

# DbInit.java

## external JSON 優先

Helidon 側では、classpath resource より external JSON を優先して読み込みます。

```java
private static final Path EXTERNAL_JSON_PATH =
        Paths.get(System.getProperty("user.dir"), "data", "schools-v2.json");
```

## JSON 読み込み順

```text
external file
↓
classpath fallback
```

## Render ログ確認

成功時は Render ログに以下のような内容が出ます。

```text
external exists = true
Loaded schools-v2 from external file
```

---

# 公開API

## 学校データ JSON API

```text
https://helidon-school-app.onrender.com/schools-v2
```

この API は、JavaFX Desktop Editor の `Download Latest Cloud DB` ボタンでも使用します。

## 学校一覧テーブル

```text
https://helidon-school-app.onrender.com/schools-v2-table
```

---

# JavaFX Desktop Editor

## 概要

JavaFX Desktop Editor は、学校データをローカルで確認・編集するためのデスクトップアプリです。

主な用途は以下です。

```text
学校データの一覧表示
JSONの手動編集
Cloud側の最新DB取得
編集内容の保存
GitHub / Render への反映補助
```

## ローカル上の場所

通常は以下のフォルダにあります。

```text
$HOME/projects/school-data-editor
```

## JavaFX アプリ本体

```text
src/main/java/com/example/editor/App.java
```

## ダブルクリック用アプリ

jpackage で作成した macOS 用アプリは以下です。

```text
$HOME/projects/school-data-editor/dist/School Data Editor.app
```

---

# JavaFX Desktop Editor の重要ボタン

## Import JSON

ローカル JSON ファイルを読み込み、現在の一覧を置き換えます。

---

## Import Updates

差分更新用 JSON を読み込み、既存データと突き合わせて反映します。

---

## Download Latest Cloud DB

Render の `/schools-v2` API から最新データを取得します。

取得元：

```text
https://helidon-school-app.onrender.com/schools-v2
```

このボタンを押すと、JavaFX アプリ上の一覧が Cloud 側の最新データで置き換わります。

同時に、ローカルの `schools-v2.json` にも保存します。

---

## Save

現在 JavaFX アプリ上に表示されている内容を、ローカル JSON に保存します。

---

## Publish

ローカル JSON の変更を GitHub に commit / push します。

Render は GitHub push 後に自動デプロイします。

---

## Publish to Server

管理API経由でサーバへ直接反映します。

使用する場合は、環境変数 `ADMIN_API_TOKEN` が必要です。

---

## Open Render

Render 上の公開画面をブラウザで開きます。

---

# JavaFX Editor の同期ルール

JavaFX Editor を起動したら、編集前に必ず以下のボタンを押します。

```text
Download Latest Cloud DB
```

理由は、JavaFX 側がローカル JSON を読んでいるため、起動時点のデータが Cloud 側より古い可能性があるためです。

基本運用は以下です。

```text
1. JavaFX Editor を起動
2. Download Latest Cloud DB を押す
3. Cloud側の最新データを取り込む
4. 必要箇所を編集
5. Save
6. Publish
7. Render の自動デプロイを待つ
8. Open Render で確認
```

---

# JavaFX Desktop Editor のビルド

## Maven で実行

```bash
cd $HOME/projects/school-data-editor

mvn clean javafx:run
```

## jar 作成

```bash
mvn clean package
```

## macOS アプリ作成

```bash
cd $HOME/projects/school-data-editor

rm -rf dist

mvn clean package

jpackage \
  --type app-image \
  --name "School Data Editor" \
  --input target \
  --main-jar school-data-editor-fat.jar \
  --main-class com.example.editor.Launcher \
  --dest dist
```

作成後、以下をダブルクリックして起動します。

```text
dist/School Data Editor.app
```

またはターミナルから：

```bash
open "dist/School Data Editor.app"
```

## 注意

jpackage の main class は `App` ではなく、必ず `Launcher` を指定します。

```bash
--main-class com.example.editor.Launcher
```

`com.example.editor.App` を直接指定すると、JavaFX runtime が見つからず、以下のようなエラーになる場合があります。

```text
JavaFXランタイム・コンポーネントが不足しており、このアプリケーションの実行に必要です
```

---

# ローカル Helidon repo を綺麗に作り直す方法

ローカルの `backup_myproject` が以下のような状態になった場合は、無理に `git pull` で直そうとせず、フォルダを退避して clone し直します。

```text
.DS_Store が大量にある
未追跡ファイルが大量にある
Permission denied が出る
stash が複数ある
pull できない
```

## 手順

```bash
cd $HOME/projects

mv backup_myproject backup_myproject_dirty_YYYYMMDD

git clone https://github.com/bull2023x/helidon-school-app.git backup_myproject

cd backup_myproject

git status
git log --oneline -10
git remote -v
```

期待する状態：

```text
On branch main
Your branch is up to date with 'origin/main'.

nothing to commit, working tree clean
```

remote は以下になっていることを確認します。

```text
origin  https://github.com/bull2023x/helidon-school-app.git
```

## 今後の pull

綺麗に clone し直した後は、以下で最新化できます。

```bash
cd $HOME/projects/backup_myproject

git pull origin main
```

---

# 学校データの変更差分確認

「どの学校の、どのデータが更新されたか」を確認したい場合は、`data/schools-v2.json` の commit 差分を比較します。

## 比較スクリプト例

`backup_myproject` の直下に `compare_schools.py` を作成します。

```python
import json
import subprocess

FILE_PATH = "data/schools-v2.json"

OLD_COMMIT = "origin/main~1"
NEW_COMMIT = "origin/main"

def load_json_from_git(commit):
    raw = subprocess.check_output(
        ["git", "show", f"{commit}:{FILE_PATH}"],
        text=True
    )
    return json.loads(raw)

def key(row):
    return (
        (row.get("schoolName") or "").strip(),
        (row.get("category") or "").strip()
    )

old_rows = load_json_from_git(OLD_COMMIT)
new_rows = load_json_from_git(NEW_COMMIT)

old_map = {key(r): r for r in old_rows}
new_map = {key(r): r for r in new_rows}

all_keys = sorted(set(old_map.keys()) | set(new_map.keys()))

for k in all_keys:
    old = old_map.get(k)
    new = new_map.get(k)

    school, category = k

    if old is None:
        print(f"[ADDED] {school} / {category}")
        continue

    if new is None:
        print(f"[DELETED] {school} / {category}")
        continue

    changed_fields = []

    for field in sorted(set(old.keys()) | set(new.keys())):
        old_value = old.get(field)
        new_value = new.get(field)

        if old_value != new_value:
            changed_fields.append(field)

    if changed_fields:
        print(f"[UPDATED] {school} / {category}")
        for field in changed_fields:
            print(f"  - {field}")
            print(f"    old: {old.get(field)}")
            print(f"    new: {new.get(field)}")
        print()
```

## 実行

```bash
cd $HOME/projects/backup_myproject

git fetch origin main

python3 compare_schools.py
```

## 出力例

```text
[UPDATED] ○○中学校 / 帰国入試
  - examDates
    old: ...
    new: ...

[UPDATED] △△中学校 / 英語入試
  - subjects
    old: ...
    new: ...

[ADDED] □□中学校 / 帰国生入試
```

---

# Android App

## 別プロジェクト

Android アプリは別フォルダで管理します。

```text
SchoolViewer
```

または公開用には：

```text
SchoolViewer-public
```

## Android 構成

```text
Kotlin
Jetpack Compose
Retrofit
Material3
```

## APK debug build

```bash
cd $HOME/projects/SchoolViewer/app

./gradlew assembleDebug
```

生成場所：

```text
app/build/outputs/apk/debug/app-debug.apk
```

実機またはエミュレータにインストール：

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

---

# Google Play

## クローズドテスト対応

現在、以下に対応済みです。

```text
upload key reset
App Bundle
署名鍵
Google Play closed testing
```

## 署名鍵

保存場所例：

```text
SchoolViewer/app/release-keystore.jks
```

秘密鍵類は GitHub に commit しないでください。

---

# App Bundle 生成

```bash
cd $HOME/projects/SchoolViewer

./gradlew bundleRelease
```

AAB 生成場所：

```text
app/build/outputs/bundle/release/app-release.aab
```

---

# .gitignore

Mac と Android / Java の運用上、以下は Git 管理しないようにします。

```gitignore
.DS_Store
**/.DS_Store

*.jks
*.keystore
*.pem

app/build/
target/
dist/
```

特に `.DS_Store` は Mac が自動生成する不要ファイルです。

`git pull` や merge の邪魔になることがあるため、必ず除外します。

---

# Render 再デプロイ

通常は GitHub push 後に Render が自動デプロイします。

必要に応じて、Render ダッシュボードから手動再デプロイできます。

```text
Manual Deploy
↓
Clear build cache & deploy latest commit
```

---

# 現在の完成状態

```text
GitHub Actions
BeautifulSoup 巡回
archive バックアップ
Git 履歴保存
Render 自動デプロイ
external JSON 読込
Helidon API
Android App 連携
Google Play 対応
JavaFX Desktop Editor
Download Latest Cloud DB
半自動更新
```

---

# 今後の候補

```text
差分通知
Slack通知
PR生成
PDF解析強化
AI要約
学校別更新履歴ページ
JavaFX Editor の自動バックアップ強化
```

````

上書き後、ローカルから push する手順はこれです。

```bash
cd $HOME/projects/backup_myproject

git status

git add README.md

git commit -m "Update README with JavaFX editor workflow"

git push origin main
````

### 四谷大塚の参考偏差値

備考欄には、四谷大塚公式の「2027年度用 第4回 合不合判定テスト」のAライン80偏差値（合格可能性80％）を一般入試の代表例として表示します。帰国・英語入試そのものの偏差値ではありません。４科目受験可能な回を優先し、２・４科選択の２科判定、３科目、適性検査等は区別しています。数値・男女区分・参考回・一覧掲載日程・出典・確認日を `deviationReference` に保持します。現在の入試日程は学校公式要項と試験日欄を確認してください。

学校名表記90件（立川国際の重複表記を含む）のうち89件に掲載値を付記し、金沢大学附属中学校は掲載を確認できない旨を表示します。金沢学院大学附属中学校の値は流用していません。照合記録は `data/yotsuya-a80-review-2027.json` です。学校公式の入試条件の確認状態とは別に管理し、備考の年度確認や通常の収集で参考偏差値が消えないようにしています。自動収集で偏差値を推定・更新することはありません。

## 一覧の偏差値メニュー

備考列の▼から四谷大塚Aライン80の掲載値を「45未満」「45以上55未満」「55以上65未満」「65以上」で絞り込めます。入試分類・キーワードとの条件はANDです。男女等で複数値がある場合はいずれかが該当すれば表示し、複数範囲に同じ学校が現れる場合があります。数値順の並べ替えには掲載値の最大値を使用し、未掲載・未確認は末尾に表示します。未掲載・未確認のみの表示も選べます。

管理者ログイン画面はブラウザーのパスワード管理による保存・自動入力に対応しています。ログイン名は `admin`、パスワード欄には管理者キーを使用します。保存はブラウザー側で本人が選択し、アプリはキーをURL・localStorage・sessionStorageへ書き込みません。「表示を閉じてキーを消去」は画面内のキーを消去しますが、ブラウザーに保存したパスワードは削除しません。

週次収集はGitHub Actionsの `Update schools JSON` で実行します。GitHubの予定実行は遅延・欠落することがあるため、毎時0分を避けて主実行と予備実行を設定しています。予備実行は、日本時間で同じ週の全レコードを処理した取得レポートがあり、少なくとも1件の取得が成功し、日能研PDFの確認も正常終了していればスキップします。手動実行はこの判定にかかわらず再収集します。全件取得失敗・対象数不一致の場合は公開コミット前に失敗として終了します。取得成功／失敗件数はActionsのSummaryと `data/check-report.json` で確認できます。これは取得候補の更新であり、未確認の試験日・人数などの自動確定は行いません。

2026年12月4日から、週次収集は未確認項目のあるレコードを優先します。試験日・募集人数が未確認のものを先に、次に未確認項目数の多いものから取得し、リンク先PDFの取得上限を通常の3本から最大6本に増やします。全110件の収集を続け、公開一覧のID順は変えません。`data/update-candidates.json` の各レコードに `unverifiedFields`（要確認項目）、`priorityReview`、`pdfBudget` を記録し、ActionsのSummaryに重点収集の件数を表示します。PDFを取得しても画像だけの資料・取得制限・別ページにある資料は解決できない場合があります。公式資料を読み、対象年度・方式・回・共通定員を照合してから項目別の出典と確認日時を記録し、公開します。未確認から「制度なし」への自動置換は行いません。

### 学校IDごとのWebプッシュ通知（無料構成）

一覧上部の「学校IDを選んで更新通知を受け取る・解除する」を開き、学校を選んで追加し、「登録・保存」を押してブラウザーの通知を許可します。複数校を選択できます。個別解除は「選択から外す」→「登録・保存」、全解除は「このブラウザーの通知を全て解除」です。「テスト通知」で実際の配信を確認できます（1ブラウザーにつき毎時1回まで）。

- メールアドレス、独自ドメイン、OneSignal等の追加契約は不要です。既存のRender Free・Neon Freeと、ブラウザー提供元の標準Web Push配信を使います。有料プランへの切り替え・課金サービスの追加は行いません。既存の無料枠を超えた場合は通知が利用できなくなることがあります。
- HTTPSが必要です。iPhone / iPadはiOS / iPadOS 16.4以降で「ホーム画面に追加」後、そのアイコンから開いて登録してください。端末・ブラウザーごとに登録します。通知許可・集中モード・接続状態によって未達や遅延があり、即時到達は保証しません。
- PostgreSQL接続は既存の`ANALYTICS_DATABASE_URL`（または`DATABASE_URL`）を再利用します。`PUSH_PUBLIC_ORIGIN`は既定で`https://helidon-school-app.onrender.com`。別サイトやローカルで使う場合は、そのサイトのオリジンに設定してください。
- 公開用VAPID鍵ペアは初回に自動生成し、秘密鍵はPostgreSQLの`school_push_identity`だけに保存します。公開鍵だけをブラウザーへ渡します。DBを削除・鍵を変更すると既存の通知登録は使えなくなるため、DBを保持してください。
- 登録管理用のランダムな識別子はブラウザーのlocalStorage、ハッシュと通知先・暗号化情報・学校IDはPostgreSQLに保存します。この機能は氏名・メールアドレス・IP・User-Agentを保存しません。配信先情報はブラウザー提供元のプッシュサービスも扱います。全体1,000ブラウザーまで。最後の登録保存から180日で期限切れとなります。
- 公開済みの表示内容（試験日・人数・科目・面接・資格優遇・備考・偏差値など）の差分だけを通知します。初回導入時は比較用の基準を保存し、過去の内容を一斉通知しません。取得・資料確認日時だけの変更と未承認候補は通知しません。学校データ自体の確認・公開手順は従来どおりです。
- 起動・デプロイ後と管理APIでの公開後に差分を検出します。起動中は6時間ごとにも確認します。配信待ちは永続化し、一時エラー時は約10分後に最大5回まで試みます。Renderが休止中の場合は再起動後に処理します。頻繁なDBポーリングで無料DBを起動し続ける構成にはしていません。
- 学校ごとに配信待ちを作り、同一変更の二重登録を防止します。解除時は該当する配信待ちも削除し、無効な通知先（404/410）は自動削除します。配信成功後のDB更新直前にプロセスが停止すると再送する場合がありますが、同じ通知タグで表示をまとめます。既に端末へ渡った通知の取り消しはできません。
- 送信先は対応ブラウザー提供元のHTTPSエンドポイントに限定し、リダイレクトせず送ります。登録・解除APIは推測困難なブラウザー専用識別子と同一サイトからの要求を検証します。他の利用者の登録一覧を取得するAPIはありません。

検証：`TEST_ANALYTICS_DATABASE_URL`を検証用PostgreSQLに設定して`npm run build`。テストごとに専用スキーマを作成・削除し、登録・学校の分離・個別/全解除・VAPID署名・暗号化・重複防止・再起動・再送を検証します。本番の学校内容をテスト用に書き換える必要はありません。

### 管理者へのご要望フォーム（Web3Forms Free）

タイトル直下のフォームは本文だけを受け付け、Web3Forms経由で管理者に送信します。ユーザーの氏名・メールアドレス・返信先・添付は受け付けません。入力は3,000文字まで。ブラウザーからWeb3Formsへ直接送るため、学校アプリのDB・ログ・ブラウザーの保存領域へ本文を保存しません。通信先サービスと管理者のメールでは本文を扱います。本文に個人情報を書かないよう案内します。

1. Web3Forms公式の無料フォーム作成画面（https://app.web3forms.com/onboarding/create）で受信先のメールアドレスを登録し、Gmailに届く確認メールの案内に従います。規約・プライバシーの確認はアカウント所有者が行ってください。有料プランは選択しません。
2. 発行されたフォーム用Access Keyを、RenderのEnvironmentへ `WEB3FORMS_ACCESS_KEY` として設定し、保存してデプロイします。これは公開フォーム用の識別子です。管理画面のログイン情報・Gmailのパスワードを入れないでください。受信先の実メールアドレスはソースに記載しません。
3. Web3Formsのフォーム設定で無料のhCaptchaを有効にします（有料のreCAPTCHA／Turnstileは使いません）。アプリはフォーム操作時にhCaptchaを読み込み、確認トークンを添えて送信します。Web3Forms側でもhCaptchaを必須にする設定が必要です。
4. 公開フォームからテスト本文を1通送信し、受付表示とGmailへの到着を確認します。APIの成功は受信箱への到着を保証しないため、迷惑メールも確認してください。

キー未設定・形式不正の場合は「準備中」と表示して送信を無効にします。サービス側のエラー・上限到達・通信失敗時には成功表示や本文の消去をしません。通信切断時は既に受理されている場合がある旨を表示します。Freeの月250件はWeb3Formsの現行条件に従います。追加課金や自動アップグレードの設定は行いません。

### 日能研の帰国生入試結果（2027年度）

2026年12月11日に、日能研「首都圏帰国生入試結果（日程順）」2026年12月7日更新・全4ページの2027年入試欄を照合し、既存の帰国入試33校・119区分の結果を掲載しました。前年欄を混在させず、会場・回・方式・コース・男女の区分を保持します。学校名は別名を明示的に対応付け、例として「順天堂理数インター」は既存ID24の「宝仙学園 理数インター」へ紐付けています。既存一覧に対応する帰国入試行がない24グループは公開一覧へ無理に追加せず、照合記録に残しています。

- 元資料： https://www.nichinoken.co.jp/np5/nnk/ngs/pdf/2027kekka.pdf
- 照合済み結果：`data/nichinoken-results-2027.json`。PDFのSHA-256・資料更新日・確認日時・ページ・学校ID・回・性別・人数・掲載合格率を記録。
- 照合記録：`data/nichinoken-import-review-2027.json`。採用・対象外のグループと、定員・日程の相違を保存。
- 各学校の`admissionResults`に公開用の区分別結果を保持。受験者数・合格者数・計算した合格率を表示し、実質倍率は受験者数÷合格者数を小数2桁に四捨五入。合格者0人は倍率算出不可、受験者0人は合格率算出不可。PDFで合格率が空欄でも人数から計算する場合があり、計算方法を結果欄に明記しています。
- 結果が多い学校は結果欄の赤い枠を開くと区分別の人数・倍率を確認できます。受験者を回・会場・コース・男女をまたいで合算せず、PDFの一部回だけから学校全体の倍率を作りません。
- 日本時間の閲覧日より前の日程を終了扱いとし、試験当日は終了扱いにしません。学校公式資料で確認済みの掲載日程がすべて過去の場合だけ学校行全体をグレーにします。一部の日程が未来の場合は、日能研に掲載された終了回の結果カードだけをグレーにします。結果未掲載の終了行には倍率未確認と表示し、架空の倍率を補いません。
- 未確認の定員5校（ID5・9・34・95・96）を`referenceFacts`で参考補完します。`fieldVerification`には学校公式確認として登録せず、学校公式未確認・日能研補完の表示を残します。確認済みの公式定員を上書きせず、かえつ有明・山脇学園・東京女学館の定員相違、理数インターの日程相違は注記しています。面接や英語資格優遇など、結果PDFに載っていない内容は推測しません。
- 週次収集で日能研PDFの内容をSHA-256で比較し、変更があれば学校・回・会場・性別の照合と人数・年度・合格率の検証後に自動反映します。詳細は次の節を参照してください。年度が切り替わると旧年度の結果と補完値を表示対象から外します。
- 結果の人数や補完した定員が変わった場合は既存Webプッシュ通知の変更対象になります。資料確認日時だけの変更は通知しません。

検証：`python -m unittest discover -s tests -p 'test_*.py' -v`、`python scripts/validate_admissions.py`、`npm run build`。


### 日能研PDFの週次自動更新と保守スキル

広尾学園（ID32）・広尾学園小石川（ID34）は、2026-12-19に各校公式PDFの2027年度帰国生結果を照合し、`officialAdmissionResults` に記録しました。監査用転記は `data/school-official-results-2027.json`。画面では学校公式を優先し、公式出典PDF・確認日を表示します。男女計は公式表の合計値、特待生は合格者の内数です。算出倍率（小数2桁）と学校公表倍率（小数1桁）を区別します。学校公式PDFの更新は別途照合が必要で、下記の日能研自動更新処理とは独立しています。

**運用確認状況（2026-12-11）：** Macでの公式PDF取得・119区分の照合は成功しましたが、GitHub Actionsからの取得は通常アクセスと再試行の両方でHTTP 403となりました。週次処理への組み込みは済んでいますが、クラウドからの日能研データ自動取得は未完了です。取得失敗時は前回の結果を保持し、学校公式データの検証・保存は継続し、ジョブ末尾で日能研の失敗を明示します。アクセス制限の回避や有料サービス追加は行いません。

既存の月曜03:17 JST（予備09:47 JST）のGitHub Actionsに `python scripts/update_nichinoken.py` を組み込みました。Macの電源やCodexの起動状態に依存しません。毎回公式PDFを取得してSHA-256を比較し、同一内容なら結果データを変更しません。差分があれば2027年入試欄だけを解析し、確認済み119区分を行番号・ページ番号ではなく学校・方式・会場・日付・区分内の順序で照合して更新します。

- 学校別名は `data/nichinoken-mapping-2027.json` の明示対応を使い、類似名によるあいまい一致をしません。新しい単純な回は、学校・男女区分が一意で、学校公式で確認済みの日程に一致し、結果が揃った場合に追加できます。
- 複数コース・会場の区別が曖昧な新規区分、日程不一致、数字が未掲載の区分は確認待ちとしてレポートに記録します。既存区分の消失・グループ構造変更・不正な人数・古い年度・古い版・PDF形式変更・取得失敗は処理を失敗させ、公開データを変更しません。予備実行で再確認します。
- 学校公式の定員や確認証拠を自動上書きせず、日能研による定員補完は `referenceFacts` として分離します。旧資料の相違注記は資料日付を付けた履歴として保持します。PDF更新日表示はデータに追従します。
- `data/nichinoken-check-report.json` とActions Summaryで `unchanged`（同一）・`updated`（更新）・`blocked`（要確認／取得失敗）を確認できます。候補や対象外の学校名もレポートに含みます。失敗時のレポートはActionsの `nichinoken-weekly-check` artifactに30日間残します。
- 全検証後、学校JSON・日能研結果・対応表・実行結果を同じコミットでGitHubへ反映し、既存のRender自動デプロイで公開します。有料API・LLM APIキーは不要です。
- 実PDFのオフライン照合：`python scripts/update_nichinoken.py --pdf /path/to/official.pdf --verify-layout`。取得済みPDFでも、現在の版と異なる場合は検証後にデータを書き換えます。通常のネットワーク確認は `python scripts/update_nichinoken.py` です。

保守時は [.agents/skills/school-library-maintenance/SKILL.md](.agents/skills/school-library-maintenance/SKILL.md) に従ってください。自動更新処理はGitHub Actionsが実行し、スキルは手動保守時のCodexの作業手順です。

## 希望条件からの学校検索

学校一覧の「希望から学校を探す」では、「2月の英語入試で英検2級の記載がある学校」のように入力できます。現在の対象年度の掲載データから、入試区分・試験月・英語資格の記載・面接・学校名に合う候補を最大5件表示します。試験日や英語資格などの根拠は、対象年度の確認済み公式資料にリンクします。英語資格の記載は出願資格や合格の判定に使いません。学校ごとの掲載行が対象なので、同じ行の条件が同じ入試回に適用されるかは公式資料で確認してください。

Cloudflare **Workers Free** のアカウントを確認し、Schoolアプリ専用のWorkers AI用トークンを発行した場合は、Renderの環境変数 `CLOUDFLARE_ACCOUNT_ID` と `CLOUDFLARE_API_TOKEN` を設定できます。利用者がAIを選んだ場合、抽出した条件ラベルと確認済みの公開情報をCloudflareに送り、既存候補の順番だけを調整します。入力文や利用者の氏名・連絡先は送信せず、候補・根拠・リンクはアプリ側で生成します。未設定時や無料枠超過などのエラー時は通常の学校検索を使います。 [Workers AI REST API](https://developers.cloudflare.com/workers-ai/get-started/rest-api/) · [無料枠](https://developers.cloudflare.com/workers-ai/platform/pricing/)
