"""Keep the deployable JSON and classpath fallback in sync with the entry-year policy."""
import argparse
from copy import deepcopy
from datetime import datetime
import json
from pathlib import Path
from urllib.parse import urlparse
from datetime import date
from admission_rules import target_admission_year

ROOT = Path(__file__).resolve().parent.parent
FIELDS = ('capacity','examDates','subjects','alternateSubjects','interview','englishQualificationBenefit','notes')
OFFICIAL_RESULT_SOURCES = {
    (2027, 32): 'https://www.hiroogakuen.ed.jp/2027happyou/2027kikokunyushikekka-j.pdf',
    (2027, 34): 'https://hiroo-koishikawa.ed.jp/hk/wp-content/uploads/2026/12/e45b76ea84f89d1ed270eb2b98a3afdb.pdf',
}

def verified(row, field, year):
    proof = (row.get('fieldVerification') or {}).get(field) or {}
    if proof.get('admissionYear') != year: return False
    try:
        uri = urlparse(proof.get('sourceUrl',''))
        when = datetime.fromisoformat(proof.get('verifiedAt',''))
        return uri.scheme in ('http','https') and bool(uri.hostname) and when.utcoffset() is not None
    except (ValueError, TypeError): return False

def normalize(records, year):
    result = deepcopy(records)
    ids = [r['id'] for r in result]
    if len(ids) != len(set(ids)): raise ValueError('Duplicate school IDs')
    for row in result:
        if not row.get('schoolName'): raise ValueError('School name is required')
        reference = row.get('deviationReference')
        if reference and reference.get('admissionYear') != year:
            row.pop('deviationReference', None)
        elif reference:
            for entry in reference.get('entries', []):
                if type(entry.get('value')) is not int or not 1 <= entry['value'] <= 100:
                    raise ValueError(f"Invalid A80 reference: {row['schoolName']}")
                source = urlparse(entry.get('sourceUrl', ''))
                if source.scheme != 'https' or source.hostname != 'www.yotsuyaotsuka.com':
                    raise ValueError(f"A80 requires an official Yotsuya source: {row['schoolName']}")
        for reference_name in ('admissionResults', 'referenceFacts', 'officialAdmissionResults'):
            reference = row.get(reference_name)
            if reference and reference.get('admissionYear') != year:
                row.pop(reference_name, None)
                continue
            if not reference: continue
            if reference_name == 'officialAdmissionResults':
                if (reference.get('publisher') != '学校公式' or not OFFICIAL_RESULT_SOURCES.get((year, row['id']))
                        or reference.get('sourceUrl') != OFFICIAL_RESULT_SOURCES[(year, row['id'])]):
                    raise ValueError('Official result requires the reviewed school PDF')
            elif (reference.get('publisher') != '日能研' or reference.get('sourceUrl') !=
                    f'https://www.nichinoken.co.jp/np5/nnk/ngs/pdf/{year}kekka.pdf'):
                raise ValueError('Result references require the reviewed Nichinoken source')
            if '帰国' not in row.get('category', ''):
                raise ValueError('Returnee results cannot be attached to an English/general row')
            seen = set()
            for entry in reference.get('entries', []):
                if entry['schoolId'] != row['id'] or entry['resultId'] in seen:
                    raise ValueError('Result school mismatch or duplicate result')
                seen.add(entry['resultId'])
                counts = [entry.get(f) for f in ('applicants', 'examined', 'passed')]
                if any(type(n) is not int or n < 0 for n in counts) or not counts[2] <= counts[1] <= counts[0]:
                    raise ValueError('Invalid result counts')
                start, end = date.fromisoformat(entry['examDate']), date.fromisoformat(entry['examEndDate'])
                if start > end or start.year not in (year-1, year) or end.year not in (year-1, year):
                    raise ValueError('Result date belongs to the wrong cohort')
                if reference_name == 'officialAdmissionResults':
                    if entry['examDate'] not in row.get('examDates', '') or not verified(row, 'examDates', year):
                        raise ValueError('Official result date must match the verified school schedule')
                    scholarship = entry.get('scholarshipPassed')
                    if scholarship is not None and (type(scholarship) is not int or not 0 <= scholarship <= counts[2]):
                        raise ValueError('Scholarships must be included within accepted applicants')
                    ratio = entry.get('reportedRatio')
                    if ratio is not None and (type(ratio) not in (int, float) or not counts[2]
                            or abs(ratio-counts[1]/counts[2]) > .051):
                        raise ValueError('Official published ratio disagrees with counts')
                rate = entry.get('reportedPassRate')
                if rate is not None and (not isinstance(rate, (int, float)) or not 0 <= rate <= 100
                        or not counts[1] or abs(rate-100*counts[2]/counts[1]) > .051):
                    raise ValueError('Reported pass rate disagrees with counts')
        for field in FIELDS:
            if not verified(row,field,year): row[field] = f'{year}年度の公式情報を未確認'
        row['targetAdmissionYear'] = year
        key_facts = verified(row,'examDates',year) and verified(row,'capacity',year)
        row['verificationStatusLabel'] = '日程・人数を確認済み' if key_facts else '一部確認済み' if any(verified(row,f,year) for f in FIELDS) else '未確認'
        if row.get('admissionYear') != year:
            row['verifiedAt'] = ''
            row['verificationNote'] = f'{year}年度の該当入試区分を公式資料で確定できていません。未確認は未公表を意味しません。'
        row.pop('lastCheckedAt',None)
    return result

def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--sync',action='store_true')
    args = parser.parse_args()
    canonical = ROOT/'data/schools-v2.json'
    fallback = ROOT/'src/main/resources/data/schools-v2.json'
    original = json.loads(canonical.read_text(encoding='utf-8'))
    normalized = normalize(original,target_admission_year())
    if args.sync:
        text = json.dumps(normalized,ensure_ascii=False,indent=2)+'\n'
        canonical.write_text(text,encoding='utf-8');fallback.write_text(text,encoding='utf-8')
    else:
        if normalized != original: raise SystemExit('Admissions fields need normalization: run with --sync')
        if json.loads(fallback.read_text(encoding='utf-8')) != original: raise SystemExit('Classpath data differs from canonical data')
    print(f'PASS: {len(normalized)} records, {target_admission_year()} April entry, matching deployable JSON copies')

if __name__ == '__main__': main()
