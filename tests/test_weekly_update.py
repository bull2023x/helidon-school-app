import sys
import unittest
from datetime import datetime
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'scripts'))
from weekly_update import already_collected


class WeeklyUpdateTest(unittest.TestCase):
    def report(self, finished, **changes):
        return dict({'finishedAt': finished, 'checked': 110, 'retrieved': 100,
                     'failed': 10, 'targetAdmissionYear': 2027}, **changes)

    def test_backup_skips_this_week_but_not_last_week_in_japan(self):
        now = datetime.fromisoformat('2026-11-30T09:47:00+09:00')
        self.assertTrue(already_collected(self.report('2026-11-29T18:30:00+00:00'), 110, now))
        self.assertFalse(already_collected(self.report('2026-11-29T14:59:59+00:00'), 110, now))

    def test_missing_failed_partial_or_future_reports_do_not_suppress_a_retry(self):
        now = datetime.fromisoformat('2026-11-30T09:47:00+09:00')
        for changes in ({'retrieved': 0, 'failed': 110}, {'checked': 109},
                        {'failed': 0}, {'targetAdmissionYear': 2026}):
            report = self.report('2026-11-30T03:30:00+09:00')
            report.update(changes)
            self.assertFalse(already_collected(report, 110, now))
        self.assertFalse(already_collected({}, 110, now))
        self.assertFalse(already_collected(self.report('2026-11-30T10:00:00+09:00'), 110, now))
        self.assertFalse(already_collected(self.report('2026-11-30T03:30:00'), 110, now))


if __name__ == '__main__':
    unittest.main()
