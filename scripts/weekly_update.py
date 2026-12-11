"""Gate a backup collection by the current Japan-time week and summarize results."""
import argparse
from datetime import datetime, timedelta
import json
import os
from pathlib import Path
from zoneinfo import ZoneInfo

JAPAN = ZoneInfo("Asia/Tokyo")


def already_collected(report, expected, now):
    try:
        finished = datetime.fromisoformat(report["finishedAt"])
        if finished.utcoffset() is None:
            return False
        local_now = now.astimezone(JAPAN)
        week = (local_now - timedelta(days=local_now.weekday())).replace(
            hour=0, minute=0, second=0, microsecond=0)
        return (week <= finished.astimezone(JAPAN) <= local_now
                and report.get("targetAdmissionYear") == local_now.year + (local_now.month >= 4)
                and report["checked"] == expected and report["retrieved"] > 0
                and report["retrieved"] + report["failed"] == expected)
    except (KeyError, TypeError, ValueError):
        return False


def already_checked_nichinoken(report, now):
    try:
        checked = datetime.fromisoformat(report['checkedAt'])
        local_now = now.astimezone(JAPAN)
        week = (local_now - timedelta(days=local_now.weekday())).replace(hour=0,minute=0,second=0,microsecond=0)
        return (checked.utcoffset() is not None and week <= checked.astimezone(JAPAN) <= local_now
                and report.get('admissionYear') == local_now.year + (local_now.month >= 4)
                and report.get('status') in ('unchanged','updated')
                and bool(report.get('sha256')))
    except (KeyError,TypeError,ValueError):
        return False


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("action", choices=("due", "summary"))
    parser.add_argument("--report", type=Path, default=Path("data/check-report.json"))
    parser.add_argument("--records", type=Path, default=Path("data/schools-v2.json"))
    args = parser.parse_args()
    records = json.loads(args.records.read_text())
    expected = len(records)
    try:
        report = json.loads(args.report.read_text())
    except (OSError, ValueError):
        report = {}
    try:
        nichinoken = json.loads((args.report.parent/'nichinoken-check-report.json').read_text())
    except (OSError, ValueError):
        nichinoken = {}
    if args.action == "due":
        force = os.environ.get("FORCE_REFRESH", "false").lower() == "true"
        due = force or not (already_collected(report, expected, datetime.now(JAPAN))
                            and already_checked_nichinoken(nichinoken, datetime.now(JAPAN)))
        print("run_update=" + str(due).lower())
        return 0
    checked, retrieved, failed = (report.get(k, 0) for k in ("checked", "retrieved", "failed"))
    valid = (checked == expected and retrieved > 0 and retrieved + failed == checked
             and already_collected(report, expected, datetime.now(JAPAN)))
    text = ("## 学校情報の週次収集\n\n"
            f"- 収集終了：{report.get('finishedAt', '不明')}\n"
            f"- 対象：{checked}/{expected}件\n"
            f"- 取得成功：{retrieved}件／取得失敗：{failed}件\n"
            f"- 未確認の重点収集：{report.get('priorityRecords', 0)}件／未確認項目：{report.get('unverifiedFields', 0)}項目\n"
            f"- 公開内容への自動適用：{report.get('appliedFields', 0)}項目\n\n"
            "取得成功は入試内容の確認済みを意味しません。変更候補は年度・方式を照合後に反映します。\n"
            "未確認項目・優先順と取得失敗の詳細は data/update-candidates.json に記録します。\n")
    print(text)
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as out:
            out.write(text)
    if not valid:
        raise SystemExit("Collection incomplete or no sources retrieved; refusing to publish as successful.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
