---
name: school-library-maintenance
description: Maintain bull2023x/helidon-school-app, including weekly official-school collection, Nichinoken returnee-result refresh, source reconciliation, tests and Render publication. Use for this school app's maintenance and data updates.
---

# 学校情報ライブラリの保守

対象は `bull2023x/helidon-school-app`。公開ページは https://helidon-school-app.onrender.com/schools-v2-table 。リポジトリのルートで作業する。個人の絶対パス・実名・メール・認証値をGitHubに追加しない。手動コミットの作者は `bull2023x <maintainer@example.invalid>`。週次処理は既存GitHub Actionsで動き、MacやCodexを起動しておく必要はない。

## 週次更新

`.github/workflows/update-schools.yml` の月曜03:17 JSTと予備09:47 JSTを使用する。学校収集と日能研PDF確認の両方が今週正常終了した場合だけ予備実行を省略する。新しいCodex定期タスク・Macのcronを重複作成しない。

- 学校公式サイト：`scripts/update_schools.py --input data/schools-v2.json --output data/schools-v2.json --pretty --refresh --prioritize-unverified --priority-max-pdfs 6`。取得候補を学校公式の確認済み事実と取り違えない。
- 日能研：`python scripts/update_nichinoken.py`。対象年度の公式URL `https://www.nichinoken.co.jp/np5/nnk/ngs/pdf/{year}kekka.pdf` の内容をSHA-256で比較する。2027年度の基準版は2026年12月7日更新で、初回確認は33校119区分。
- 日能研PDFが同一なら結果を書き換えない。変更時は対象年度欄だけを読み、明示的な学校別名・方式・会場・日付・男女区分を照合して更新する。新規の単純な回は学校公式確認済み日程に一致し、区分・結果が一意な場合に限り追加する。
- `python scripts/validate_admissions.py --sync` で canonical JSONとクラスパス用JSONを同期し、年度・人数・出典を検証する。

4月の対象年度切替時は、旧年度の対応表をそのまま流用しない。新年度の公式PDF・学校日程・基準データを照合して新年度の結果ファイルと対応表を用意する。基準版がない場合の `blocked` を解除するために年度だけを書き換えない。

## 対応が止まった場合

`data/nichinoken-check-report.json` とActions Summaryを読む。失敗時はActionsの `nichinoken-weekly-check` artifactも利用できる。`blocked`を成功に見せたり、失敗レポートを編集して予備実行を抑止しない。

2026-12-11のクラウド実行では、日能研公式PDFがGitHub ActionsにHTTP 403を返した（同日のMacからは取得成功）。クラウドでの取得・自動反映が確認できるまでは、運用完了と報告しない。アクセス制限を迂回せず、取得できなければ前回データを保持する。日能研ステップの失敗後も学校公式データの検証・保存と失敗レポートの保存は継続し、ジョブ末尾で失敗を明示する。通常の予備実行で再確認する。

PDFを実際に読んで次を区別する。

- 学校名の類似だけで照合しない。佼成学園と佼成学園女子、実践学園と実践女子、神奈川学園と神奈川大学附属、静岡聖光と聖光学院は別校。帰国結果を英語入試行へ入れない。
- 表の前年欄を今年欄へ流用しない。男女・コース・会場を無断で合算しない。空欄を0や「制度なし」に変換しない。受験者数÷合格者数が実質倍率。合格者0人は算出不可。
- 既存区分の消失・結合セル構造変更・不正な人数・年度や版の逆行・PDF形式変更では公開データを保持する。あいまいな新規区分や日程不一致は確認待ちにする。照合後に対応表を更新し、解析を再実行する。単に行番号を付け直して対応済みにしない。
- 学校公式の定員・日程を日能研値で上書きせず、参考補完は `referenceFacts` に分離する。公式証拠は `fieldVerification`、結果は `admissionResults`、照合済み全体は `data/nichinoken-results-{year}.json`。
- 終了表示は日本時間。今後の掲載日程が残る学校行全体はグレーにしない。終了回の結果をグレーにし、倍率は赤い四角枠。結果・日能研資料更新日・出典ページを表示する。

実PDFを取得できる場合は `python scripts/update_nichinoken.py --pdf /path/to/official.pdf --verify-layout` で照合できる。このコマンドは版が変わっていれば検証後にデータを更新する。試行用には隔離したコピーと `--root` を使い、本番値をテスト用に変えない。

## 検証と公開

広尾学園（ID32）・広尾学園小石川（ID34）の2027年度帰国生結果は、2026-12-19に学校公式PDFと照合済み。`officialAdmissionResults` と `data/school-official-results-2027.json` に出典・資料確認日・SHA-256・転記内容・発見元投稿を記録する。表示は学校公式を優先し、日能研の `admissionResults` と出典を混ぜない。学校公式結果の更新はPDFを再照合して行う（現状の日能研週次処理が学校公式PDFも自動解析するとは説明しない）。新しい公式URLや学校を追加する際はPythonとJavaの出典許可表も確認する。男女計は公式表に明記された集計値だけを使い、男女別と重複加算しない。特待生は合格者の内数で加算しない。合格率は小数1桁、算出倍率は小数2桁、学校公表倍率は原資料の小数1桁として区別する。引用された2026年度の結果や2月の予想を2027年度の結果へ転記しない。

変更に応じて `python -m unittest discover -s tests -p 'test_*.py' -v`、`python scripts/validate_admissions.py`、`npm run build` を実行する。解析変更時は実PDFと固定された検証用セルデータの両方を確認し、別校・別区分への誤配属、既存行消失、0除算、失敗時の公開ファイル保持を検証する。固定の119件を本番の将来の上限にしない。

ユーザーから公開まで依頼されている場合はGitHubへpushし、GitHub ActionsとRenderの反映、公開画面を確認する。ソート・リセット・偏差値、公開カウンター、Webプッシュ、要望フォームを維持する。無料構成を維持し、有料プランやLLM APIを追加しない。管理キー・DB URL・Web3Formsの設定値をログやスキルへ埋め込まない。
