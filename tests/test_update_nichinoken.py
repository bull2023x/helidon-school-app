import contextlib
from copy import deepcopy
from datetime import datetime
from hashlib import sha256
import io
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'scripts'))
import update_nichinoken as update
from weekly_update import already_checked_nichinoken
ROOT=Path(__file__).resolve().parents[1]
NOW=datetime.fromisoformat('2026-12-14T03:17:00+09:00')

class NichinokenAutoUpdateTest(unittest.TestCase):
    def setUp(self):
        self.doc=json.loads((ROOT/'tests/fixtures/nichinoken-layout-20261207.json').read_text())
        # The reviewed fixture remains fixed while the production snapshot evolves.
        self.base=json.loads((ROOT/'tests/fixtures/nichinoken-baseline-20261207.json').read_text())
        self.registry=json.loads((ROOT/'tests/fixtures/nichinoken-mapping-20261207.json').read_text())
        self.schools=json.loads((ROOT/'data/schools-v2.json').read_text())
        by_id={r['id']:r for r in self.schools}
        for sid in {e['schoolId'] for e in self.base['entries']}:
            by_id[sid]['admissionResults']={k:v for k,v in self.base.items() if k!='entries'}
            by_id[sid]['admissionResults']['entries']=[deepcopy(e) for e in self.base['entries'] if e['schoolId']==sid]

    def plan(self):return update.plan(self.doc,self.base,self.registry,self.schools,'new-sha',NOW)

    def test_real_reviewed_cell_fixture_reproduces_all_119_statistical_rows(self):
        rows,source,mapping,report=self.plan()
        self.assertEqual(source['entries'],self.base['entries'])
        self.assertEqual(report['changedResults'],0)
        self.assertEqual(report['resultRows'],119)
        self.assertEqual(len(mapping['identities']),119)
        self.assertEqual(
            [r.get('officialAdmissionResults') for r in rows],
            [r.get('officialAdmissionResults') for r in self.schools])

    def test_changed_counts_update_only_the_correct_school_round_and_sex(self):
        row=next(r for r in self.doc['rows'] if update.deduplicate(r['school'])=='開智日本橋' and r['page']==3 and r['sex']=='男')
        row.update(examined='70',reportedPassRate='35.7%')
        rows,source,_,report=self.plan()
        changed=[e for e in source['entries'] if e not in self.base['entries']]
        self.assertEqual(len(changed),1);e=changed[0]
        self.assertEqual((e['schoolId'],e['sex'],e['examDate'],e['examined'],e['passed']),(97,'男子','2026-11-23',70,25))
        self.assertEqual(report['changedResults'],1)
        self.assertTrue(all(r.get('admissionResults') is None for r in rows if r['id']==98))
        self.assertEqual([r['capacity'] for r in rows],[r['capacity'] for r in self.schools])

    def test_new_simple_round_requires_unique_alias_and_verified_exam_date(self):
        self.doc['sourceUpdatedAt']='2026-12-14'
        raw={'school':'公文国際','round':'帰国生','date':'12月12日','type':'','sex':'男女',
             'capacity':'10','applicants':'20','examined':'18','passed':'12','reportedPassRate':'66.7%','page':5}
        self.doc['rows'].append(raw)
        rows,source,_,report=self.plan()
        self.assertEqual(len(source['entries']),120)
        self.assertEqual(source['entries'][-1]['schoolId'],11)
        raw['date']='12月11日'
        _,source,_,report=self.plan()
        self.assertEqual(len(source['entries']),119)
        self.assertTrue(any('schedule' in p['reason'] for p in report['pending']))
        raw['school']='神奈川学園'
        _,source,_,report=self.plan()
        self.assertEqual(len(source['entries']),119)
        self.assertIn('神奈川学園',report['unmatchedSourceSchools'])

    def test_missing_existing_row_wrong_cohort_old_source_and_invalid_counts_block(self):
        broken=[]
        doc=deepcopy(self.doc);doc['rows'].pop(0);broken.append(doc)
        doc=deepcopy(self.doc);doc['admissionYear']=2026;broken.append(doc)
        doc=deepcopy(self.doc);doc['sourceUpdatedAt']='2026-12-06';broken.append(doc)
        doc=deepcopy(self.doc);doc['rows'][0]['passed']='999';broken.append(doc)
        for doc in broken:
            with self.assertRaises(ValueError):update.plan(doc,self.base,self.registry,self.schools,'bad',NOW)

    def test_merged_group_shape_change_cannot_shift_results_into_another_course(self):
        self.doc['rows'].insert(0,deepcopy(self.doc['rows'][0]))
        with self.assertRaisesRegex(ValueError,'shape'):self.plan()

    def stage(self,temp):
        root=Path(temp);data=root/'data';data.mkdir()
        for name,obj in [('schools-v2.json',self.schools),('nichinoken-results-2027.json',self.base),('nichinoken-mapping-2027.json',self.registry)]:
            (data/name).write_text(json.dumps(obj,ensure_ascii=False))
        return root

    def test_same_pdf_is_downloaded_but_does_not_parse_or_rewrite_facts(self):
        with tempfile.TemporaryDirectory() as temp:
            root=self.stage(temp);body=b'%PDF-test-unchanged'
            base=deepcopy(self.base);base['sha256']=sha256(body).hexdigest()
            (root/'data/nichinoken-results-2027.json').write_text(json.dumps(base))
            before=(root/'data/schools-v2.json').read_bytes()
            with patch.object(update,'fetch_pdf',return_value=body) as fetch,patch.object(update,'read_pdf') as parse,contextlib.redirect_stdout(io.StringIO()):
                self.assertEqual(update.run(root,now=NOW),0)
            fetch.assert_called_once();parse.assert_not_called()
            self.assertEqual((root/'data/schools-v2.json').read_bytes(),before)
            report=json.loads((root/'data/nichinoken-check-report.json').read_text())
            self.assertEqual(report['status'],'unchanged')
            self.assertTrue(already_checked_nichinoken(report,NOW))

    def test_update_is_persisted_only_after_full_validation_and_failed_run_retains_public_files(self):
        for fail in (False,True):
            with tempfile.TemporaryDirectory() as temp:
                root=self.stage(temp);before={p.name:p.read_bytes() for p in (root/'data').iterdir()}
                doc=deepcopy(self.doc)
                if fail:doc['rows'].pop(0)
                else:doc['rows'][0].update(examined='21',passed='21')
                with patch.object(update,'fetch_pdf',return_value=b'%PDF-new'),patch.object(update,'read_pdf',return_value=doc),contextlib.redirect_stdout(io.StringIO()):
                    self.assertEqual(update.run(root,now=NOW),int(fail))
                report=json.loads((root/'data/nichinoken-check-report.json').read_text())
                if fail:
                    self.assertEqual(report['status'],'blocked')
                    for name,content in before.items():self.assertEqual((root/'data'/name).read_bytes(),content)
                    self.assertFalse(already_checked_nichinoken(report,NOW))
                else:
                    self.assertEqual(report['status'],'updated')
                    source=json.loads((root/'data/nichinoken-results-2027.json').read_text())
                    self.assertEqual(source['entries'][0]['examined'],21)

    def test_weekly_backup_retries_failed_or_old_nichinoken_checks(self):
        good={'checkedAt':NOW.isoformat(),'admissionYear':2027,'status':'updated','sha256':'digest'}
        self.assertTrue(already_checked_nichinoken(good,NOW))
        for change in ({'status':'blocked'},{'admissionYear':2026},{'checkedAt':'2026-12-07T03:17:00+09:00'},{'sha256':''}):
            self.assertFalse(already_checked_nichinoken({**good,**change},NOW))

if __name__=='__main__':unittest.main()
