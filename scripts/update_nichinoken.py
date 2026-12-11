#!/usr/bin/env python3
"""Refresh reviewed returnee results; identity changes fail closed before publication."""
from __future__ import annotations
import argparse
from collections import defaultdict
from copy import deepcopy
from datetime import date, datetime
from hashlib import sha256
from io import BytesIO
import json
import os
from pathlib import Path
import re
import unicodedata
from zoneinfo import ZoneInfo

import pdfplumber
import requests
from admission_rules import target_admission_year
from validate_admissions import normalize, verified

ROOT = Path(__file__).resolve().parents[1]
JAPAN = ZoneInfo('Asia/Tokyo')
LIMIT = 10 * 1024 * 1024
SUCCESS = ('unchanged', 'updated')


def compact(value):
    return re.sub(r'\s+', '', unicodedata.normalize('NFKC', str(value or ''))).replace('NEW', '')


def deduplicate(value):
    value = compact(value)
    for size in range(1, len(value)//2+1):
        if len(value) % size == 0 and value[:size] * (len(value)//size) == value:
            return value[:size]
    return value


def group_key(row, school_id):
    # No page number, row number, statistics or capacity in the identity.
    return '|'.join((str(school_id), deduplicate(row['round']), deduplicate(row['date'])))


def source_rows_keyed(raw_rows, aliases):
    groups = defaultdict(list)
    unmatched = set()
    for row in raw_rows:
        school = deduplicate(row['school'])
        sid = aliases.get(school)
        if sid is None:
            unmatched.add(school)
            continue
        groups[group_key(row, sid)].append(row)
    keyed = []
    for key, group in groups.items():
        # The row ordinal is scoped to the complete venue/round/date group. If
        # that group's shape changes, the count check below refuses reassignment.
        for ordinal, row in enumerate(group):
            keyed.append((key + '|' + str(ordinal), int(key.split('|')[0]), row, len(group)))
    return keyed, sorted(unmatched)


def fetch_pdf(url):
    response = requests.get(url, headers={'User-Agent': 'SchoolDataEditor/1.0'},
                            timeout=(10, 45), stream=True, allow_redirects=False)
    with response:
        response.raise_for_status()
        if response.status_code != 200:
            raise ValueError('Official PDF redirected; source needs review')
        chunks, size = [], 0
        for chunk in response.iter_content(65536):
            size += len(chunk)
            if size > LIMIT: raise ValueError('PDF size limit exceeded')
            chunks.append(chunk)
    result = b''.join(chunks)
    if not result.startswith(b'%PDF-'): raise ValueError('Response is not a PDF')
    return result


def read_pdf(content, year):
    if not content.startswith(b'%PDF-') or len(content) > LIMIT:
        raise ValueError('Invalid PDF response')
    rows, updated_dates = [], set()
    with pdfplumber.open(BytesIO(content)) as pdf:
        if not 1 <= len(pdf.pages) <= 50: raise ValueError('Unexpected PDF page count')
        for page_number, page in enumerate(pdf.pages, 1):
            if abs(page.width - 595.2) > 2: raise ValueError('PDF layout width changed')
            text = page.extract_text() or ''
            years = re.findall(r'(20\d{2})年入試', text)
            if years[:2] != [str(year), str(year-1)]:
                raise ValueError('Current/prior-year table columns could not be verified')
            stamps = re.findall(r'(20\d{2})[.．](\d{1,2})[.．](\d{1,2})更新', text)
            if len(stamps) != 1: raise ValueError('PDF update date missing or ambiguous')
            updated_dates.add(date(*map(int, stamps[0])).isoformat())
            tables = page.find_tables()
            if len(tables) != 1: raise ValueError('PDF table structure changed')
            table = tables[0]
            chars = page.chars
            def cell_text(box):
                x0, y0, x1, y1 = box
                selected = [c for c in chars if x0 <= (c['x0']+c['x1'])/2 < x1
                            and y0 <= (c['top']+c['bottom'])/2 < y1]
                return ''.join(c['text'] for c in sorted(selected,
                    key=lambda c: (round((c['top']+c['bottom'])/6), c['x0']))).strip()
            def cell(x, y):
                boxes = [b for b in table.cells if b[0] < x < b[2] and b[1] < y < b[3]]
                if len(boxes) != 1: raise ValueError('Merged table cell could not be resolved')
                return boxes[0]
            # This block is bounded to the 2027 (current cohort) columns. Never
            # read the previous year's right-hand side as missing current facts.
            current_header = cell_text((90, 40, 350, 120))
            if str(year) + '年入試' not in compact(current_header):
                raise ValueError('Current-year table position changed')
            ys = sorted(set(round((c['top']+c['bottom'])/2, 1) for c in chars
                            if 267 <= (c['x0']+c['x1'])/2 < 286 and c['text'].isdigit()))
            for y in ys:
                if y < (120 if page_number == 1 else 97): continue
                item = {key: cell_text((left,y-3.5,right,y+3.5)) for key,left,right in (
                    ('type',221,247),('sex',247,266),('applicants',267,286),
                    ('examined',311,330),('passed',330,349),('reportedPassRate',349,374))}
                item.update({key: cell_text(cell(x,y)) for key,x in (
                    ('school',50),('round',110),('date',170),('capacity',210))})
                item['page'] = page_number
                rows.append(item)
    if len(updated_dates) != 1 or not rows: raise ValueError('Inconsistent publication dates or empty results')
    return {'admissionYear':year, 'sourceUpdatedAt':updated_dates.pop(), 'rows':rows}


def counts(row):
    values = [compact(row.get(field)) for field in ('applicants','examined','passed')]
    if not all(re.fullmatch(r'\d+', value) for value in values):
        raise ValueError('Result counts are incomplete; no zero is inferred')
    applicants, examined, passed = map(int, values)
    if not 0 <= passed <= examined <= applicants: raise ValueError('Invalid result count ordering')
    reported = compact(row.get('reportedPassRate'))
    rate = float(reported[:-1]) if re.fullmatch(r'\d+(?:\.\d+)?%', reported) else None
    if not examined and rate == 0: rate = None
    if rate is not None and (not examined or abs(rate - 100*passed/examined) > .051):
        raise ValueError('Reported pass rate disagrees with current-year counts')
    return dict(applicants=applicants, examined=examined, passed=passed, reportedPassRate=rate)


def dates(text, year):
    text = compact(text)
    pairs = re.findall(r'(\d{1,2})月(\d{1,2})日|(\d{1,2})/(\d{1,2})', text)
    parsed = []
    for m,d,m2,d2 in pairs:
        month, day = int(m or m2), int(d or d2)
        parsed.append(date(year-1 if month >= 4 else year, month, day))
    short_end = re.search(r'\d{1,2}/\d{1,2}[~〜～-](\d{1,2})(?!\d|/)', text)
    if short_end and parsed: parsed.append(parsed[0].replace(day=int(short_end[1])))
    if not parsed: raise ValueError('New round has no unambiguous exam date')
    return min(parsed).isoformat(), max(parsed).isoformat()


def plan(document, baseline, registry, schools, digest, now):
    year = baseline['admissionYear']
    if registry.get('admissionYear') != year or document['admissionYear'] != year or year != target_admission_year(now):
        raise ValueError('Admission cohort does not match the app')
    stamp = date.fromisoformat(document['sourceUpdatedAt'])
    if not date.fromisoformat(baseline['sourceUpdatedAt']) <= stamp <= now.date():
        raise ValueError('PDF is older than the published source or dated in the future')
    rows = deepcopy(schools)
    by_id = {r['id']:r for r in rows}
    aliases = registry['aliases']
    keyed, unmatched = source_rows_keyed(document['rows'], aliases)
    known = registry['identities']
    prior = {e['resultId']:e for e in baseline['entries']}
    found, identities, pending, raw_capacities = {}, deepcopy(known), [], defaultdict(list)
    for key, sid, raw, group_size in keyed:
        school = by_id.get(sid)
        if school is None or '帰国' not in school.get('category',''):
            raise ValueError('School alias is not a unique returnee row')
        identity = known.get(key)
        if identity:
            if identity['groupSize'] != group_size:
                raise ValueError('Reviewed venue/round group changed shape; review required')
            entry = deepcopy(prior[identity['resultId']])
        else:
            # New simple rounds can be imported only when metadata is explicit.
            # Multi-course or mixed-venue merged cells require manual mapping.
            group = [r for k,s,r,n in keyed if k.rsplit('|',1)[0] == key.rsplit('|',1)[0]]
            label = deduplicate(raw['round'])
            sexes = [compact(r['sex']) or (compact(r['type']) if compact(r['type']) in ('男','女','男女') else '') for r in group]
            types = {compact(r['type']) for r in group if compact(r['type']) not in ('','男','女','男女')}
            if (group_size > 2 or (group_size == 2 and sexes != ['男','女'])
                    or len(types) > 1 or len(re.findall(r'帰国|国際生|海外生', label)) > 1):
                pending.append({'schoolId':sid,'round':label,'reason':'Ambiguous course/venue/sex grouping'})
                continue
            if not re.search('帰国|国際|海外|シンガポール', label):
                pending.append({'schoolId':sid,'round':label,'reason':'Round type needs review'})
                continue
            start, end = dates(raw['date'],year)
            if date.fromisoformat(end) > stamp:
                pending.append({'schoolId':sid,'round':label,'reason':'Result date is later than source publication'})
                continue
            scheduled = set(re.findall(r'20\d{2}-\d{2}-\d{2}',school.get('examDates','')))
            if not verified(school,'examDates',year) or start not in scheduled or end not in scheduled:
                pending.append({'schoolId':sid,'round':label,'reason':'New date does not match verified school schedule'})
                continue
            sex = compact(raw['sex']) or (compact(raw['type']) if compact(raw['type']) in ('男','女','男女') else '')
            entry = {'resultId':'auto-'+sha256(key.encode()).hexdigest()[:16], 'schoolId':sid,
                     'sourceSchoolName':school['schoolName'], 'roundLabel':label + (' '+next(iter(types)) if types else ''),
                     'examDate':start,'examEndDate':end,'sex':{'男':'男子','女':'女子','男女':'男女'}.get(sex,sex)}
            identity = {'resultId':entry['resultId'],'groupSize':group_size}
        # Sex and the whole reviewed identity must remain stable even if values change.
        sex = compact(raw['sex']) or (compact(raw['type']) if compact(raw['type']) in ('男','女','男女') else '')
        if {'男':'男子','女':'女子','男女':'男女'}.get(sex,sex) != entry['sex']:
            raise ValueError('Reviewed sex classification changed')
        try: values = counts(raw)
        except ValueError:
            if key in known: raise
            pending.append({'schoolId':sid,'round':raw['round'],'reason':'Counts not yet complete'})
            continue
        entry.update(values, sourcePage=raw['page'])
        if entry['resultId'] in found: raise ValueError('Duplicate result identity')
        found[entry['resultId']] = entry
        identities[key] = identity
        cap = deduplicate(raw.get('capacity'))
        cap_label = (entry['roundLabel'], cap)
        if cap and re.fullmatch(r'(?:GLC)?(?:若干|定めず|(?:計)?\d+)',cap) and cap_label not in raw_capacities[sid]:
            raw_capacities[sid].append(cap_label)
    if set(prior) - set(found): raise ValueError('Previously published result rows are missing; refusing deletion or reassignment')
    metadata = {k:v for k,v in baseline.items() if k != 'entries'}
    metadata.update(sourceUpdatedAt=stamp.isoformat(),sha256=digest,verifiedAt=now.isoformat(timespec='seconds'))
    changed = sum(prior.get(key) != entry for key,entry in found.items())
    ordered = [found[e['resultId']] for e in baseline['entries']]
    ordered += [e for key,e in found.items() if key not in prior]
    for sid, school in by_id.items():
        entries = [e for e in ordered if e['schoolId'] == sid]
        if not entries: continue
        old = school.get('admissionResults') or {}
        publication = {**metadata, 'entries':entries}
        # Preserve historical discrepancy notes explicitly as historical notes;
        # do not present an old capacity comparison as a newly checked fact.
        if old.get('note'):
            publication['note'] = old['note'] if re.match(r'^\d{4}-\d{2}-\d{2}資料の照合注記：',old['note']) else f"{old.get('sourceUpdatedAt')}資料の照合注記：" + old['note']
        school['admissionResults'] = publication
        if (not verified(school,'capacity',year) and raw_capacities[sid]
                and raw_capacities[sid] != [tuple(pair) for pair in registry.get('capacities',{}).get(str(sid),[])]):
            school['referenceFacts'] = {**metadata, 'capacity':'。'.join(f'{label}：{cap}' for label,cap in raw_capacities[sid]) + '（日能研の定員表記。共通枠の扱い・他回は学校公式未確認）'}
    normalize(rows,year)  # Validate all result counts, source URLs, identities and rates before any writes.
    return rows, {**metadata,'entries':ordered}, {**registry,'identities':identities,'capacities':{str(sid):pairs for sid,pairs in raw_capacities.items()}}, {
        'changedResults':changed,'resultRows':len(ordered),'schools':len({e['schoolId'] for e in ordered}),
        'pending':pending,'unmatchedSourceSchools':unmatched}


def write(path, value):
    path.parent.mkdir(parents=True,exist_ok=True)
    temporary=path.with_suffix(path.suffix+'.tmp')
    temporary.write_text(json.dumps(value,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
    os.replace(temporary,path)


def run(root=ROOT, pdf=None, verify_layout=False, now=None):
    now = now or datetime.now(JAPAN)
    year = target_admission_year(now)
    report={'checkedAt':now.isoformat(timespec='seconds'),'admissionYear':year,'status':'blocked'}
    report_path=root/'data/nichinoken-check-report.json'
    try:
        source_path=root/f'data/nichinoken-results-{year}.json'
        registry_path=root/f'data/nichinoken-mapping-{year}.json'
        baseline=json.loads(source_path.read_text())
        registry=json.loads(registry_path.read_text())
        url=f'https://www.nichinoken.co.jp/np5/nnk/ngs/pdf/{year}kekka.pdf'
        report['sourceUrl']=url
        content=Path(pdf).read_bytes() if pdf else fetch_pdf(url)
        digest=sha256(content).hexdigest()
        report['sha256']=digest
        if digest == baseline['sha256'] and not verify_layout:
            report.update(status='unchanged',resultRows=len(baseline['entries']),sourceUpdatedAt=baseline['sourceUpdatedAt'])
        else:
            document=read_pdf(content,year)
            rows, publication, mapping, details=plan(document,baseline,registry,
                json.loads((root/'data/schools-v2.json').read_text()),digest,now)
            if digest != baseline['sha256']:
                write(root/'data/schools-v2.json',rows)
                write(source_path,publication)
                write(registry_path,mapping)
            report.update(details,status='updated' if digest != baseline['sha256'] else 'unchanged',sourceUpdatedAt=publication['sourceUpdatedAt'])
    except Exception as failure:
        report.update(status='blocked',error=str(failure))
        return_code=1
    else: return_code=0
    write(report_path,report)
    text=(f"## 日能研PDFの週次確認\n\n- 状態：{report['status']}\n"
          f"- 確認日時：{report['checkedAt']}\n- 資料更新日：{report.get('sourceUpdatedAt','確認不可')}\n"
          f"- 公開結果：{report.get('resultRows','変更なし')}区分／変更：{report.get('changedResults',0)}区分\n"
          f"- エラー：{report.get('error','なし')}\n\n"
          "曖昧な対応付け・形式変更・既存区分消失は公開せず、前回の公開データを保持します。\n")
    print(text)
    if os.environ.get('GITHUB_STEP_SUMMARY'):
        with open(os.environ['GITHUB_STEP_SUMMARY'],'a') as output:output.write(text)
    return return_code


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--root',type=Path,default=ROOT)
    parser.add_argument('--pdf',type=Path,help='Use a downloaded official PDF for an offline check')
    parser.add_argument('--verify-layout',action='store_true',help='Also parse and reconcile a byte-identical PDF')
    args=parser.parse_args()
    return run(args.root,args.pdf,args.verify_layout)

if __name__=='__main__':raise SystemExit(main())
