"""School-PDF results stay separate from the independently refreshed Nichinoken data."""
import copy
import json
from pathlib import Path
import sys
import unittest

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / 'scripts'))
from validate_admissions import normalize


class SchoolOfficialResultsTest(unittest.TestCase):
    def setUp(self):
        self.rows = json.loads((ROOT / 'data/schools-v2.json').read_text())
        self.by_id = {row['id']: row for row in self.rows}

    def test_published_results_match_reviewed_pdf_transcription(self):
        audit = json.loads((ROOT / 'data/school-official-results-2027.json').read_text())
        for publication in audit['publications']:
            school = self.by_id[publication['schoolId']]
            self.assertEqual(school['officialAdmissionResults']['entries'], publication['entries'])
            self.assertEqual(school['officialAdmissionResults']['sha256'], publication['sha256'])
            groups = {}
            for entry in publication['entries']:
                groups.setdefault(entry['examDate'], []).append(entry)
            for entries in groups.values():
                self.assertEqual(len(entries), 3)
                total, male, female = entries
                self.assertEqual(total['sex'], '男女計（公式掲載）')
                for field in ('applicants', 'examined', 'passed'):
                    self.assertEqual(total[field], male[field] + female[field])
        self.assertNotIn('officialAdmissionResults', self.by_id[33])
        self.assertNotIn('officialAdmissionResults', self.by_id[35])
        self.assertEqual(normalize(self.rows, 2027), self.rows)
        self.assertNotIn('referenceFacts', self.by_id[34])
        self.assertEqual(self.by_id[34]['fieldVerification']['capacity']['sourceUrl'],
                         self.by_id[34]['officialAdmissionResults']['sourceUrl'])

    def test_invalid_or_misassigned_school_results_are_rejected(self):
        for mutation in ('source', 'school', 'scholarship', 'ratio', 'day'):
            row = copy.deepcopy(self.by_id[32])
            result = row['officialAdmissionResults']
            if mutation == 'source': result['sourceUrl'] = self.by_id[34]['officialAdmissionResults']['sourceUrl']
            if mutation == 'school': result['entries'][0]['schoolId'] = 34
            if mutation == 'scholarship': result['entries'][1]['scholarshipPassed'] = 999
            if mutation == 'ratio': result['entries'][0]['reportedRatio'] = 99
            if mutation == 'day': result['entries'][0]['examDate'] = '2026-12-16'
            with self.assertRaises(ValueError, msg=mutation):
                normalize([row], 2027)
        next_rows = normalize(self.rows, 2028)
        self.assertTrue(all(not row.get('officialAdmissionResults') for row in next_rows))


if __name__ == '__main__':
    unittest.main()
