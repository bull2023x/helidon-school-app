import copy
import json
from pathlib import Path
import sys
import unittest
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'scripts'))
from validate_admissions import normalize

ROOT=Path(__file__).resolve().parents[1]

class NichinokenResultsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.rows=json.loads((ROOT/'data/schools-v2.json').read_text())
        cls.by_id={r['id']:r for r in cls.rows}
        cls.source=json.loads((ROOT/'data/nichinoken-results-2027.json').read_text())

    def test_every_published_result_matches_reviewed_source_and_returnee_school(self):
        actual=[e for r in self.rows for e in r.get('admissionResults',{}).get('entries',[])]
        self.assertEqual(sorted(actual,key=lambda e:e['resultId']),sorted(self.source['entries'],key=lambda e:e['resultId']))
        self.assertGreaterEqual(len(actual),119)
        self.assertGreaterEqual(len({e['schoolId'] for e in actual}),33)
        self.assertEqual(len({e['resultId'] for e in actual}),len(actual))
        for e in actual:
            self.assertIn('帰国',self.by_id[e['schoolId']]['category'])
        self.assertEqual(normalize(self.rows,2027),self.rows)

    def test_supplement_does_not_mislabel_secondary_data_as_school_official(self):
        self.assertTrue({5,9,34,95,96}.issubset({r['id'] for r in self.rows if r.get('referenceFacts')}))
        for r in self.rows:
            if r.get('referenceFacts'):
                self.assertIn('未確認',r['capacity'])
                self.assertNotIn('capacity',r['fieldVerification'])
        self.assertIn('30名',self.by_id[1]['capacity'])
        self.assertIn('計40',self.by_id[1]['admissionResults']['note'])
        self.assertNotIn('admissionResults',self.by_id[98])

    def test_invalid_counts_wrong_school_and_rates_are_rejected(self):
        for change in ({'passed':9999},{'examined':-1},{'schoolId':98},{'reportedPassRate':99.9},{'examDate':'2025-11-23'}):
            row=copy.deepcopy(self.by_id[97])
            row['admissionResults']['entries'][0].update(change)
            with self.assertRaises(ValueError):normalize([row],2027)
        row=copy.deepcopy(self.by_id[97]);row['category']='英語入試'
        with self.assertRaises(ValueError):normalize([row],2027)

    def test_cohort_rollover_removes_results_and_reference_facts(self):
        next_rows=normalize(self.rows,2028)
        self.assertTrue(all(not r.get('admissionResults') and not r.get('referenceFacts') for r in next_rows))

if __name__=='__main__':unittest.main()
