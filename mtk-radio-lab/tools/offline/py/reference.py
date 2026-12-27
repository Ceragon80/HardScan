#!/usr/bin/env python3
"""The reference of the decoding, for a program and for a reader.

  python3 -I reference.py                                    docs/decoding-reference.json from the .md and the table of parameters
  python3 -I reference.py FOLDER [layout.txt.gz] [raw.bin …]  also the full reference, .md and .json, into FOLDER

The full one has the fields of all the ICD records and, with md1_mdmlayout of the phone, those of the EM messages.
That layout is private: the full reference is for the owner and does not go to the repository.
Raw recordings only add the codes and versions met to docs/icd-seen.json.
"""
import collections, glob, gzip, json, os, re, subprocess, sys
import openpyxl
R = os.path.abspath(os.path.dirname(os.path.abspath(__file__)) + '/../../..') + '/'
read = lambda f: open(f, encoding='utf8').read()
VERSION = re.search(r'versionName="([^"]+)"', read(R + 'AndroidManifest.xml'))[1]
ABOUT = {'app': 'Радиолаб ' + VERSION, 'chip': 'MT6897 (Dimensity 8300)', 'firmware': 'MOLY.NR17.R1.TC8.PR1.SP.V3.P34',
    'warning': 'Проверено на одном телефоне. На другой прошивке смещения EM, модули и версии ICD другие: сверяйте длину и версию, при расхождении не показывайте число.',
    'icd_offsets': 'биты от первого байта после версии, младший бит первым', 'em_offsets': 'байты от начала кадра 0x13'}
esc = lambda s: re.sub(r'\s+', ' ', str(s if s is not None else '')).replace('|', '/')

def sections(text):
    """Every heading of the text with its paragraphs and tables."""
    out = []; cur = None; head = None
    for l in text.split('\n'):
        m = re.match(r'(#+) (.*)', l)
        if m: cur = {'title': m[2], 'level': len(m[1]), 'text': [], 'tables': []}; out.append(cur); head = None; continue
        if l.startswith('|'):
            c = [x.strip().replace('`', '') for x in l.strip().strip('|').split('|')]
            if all(re.fullmatch(r':?-+:?', x) for x in c): continue
            if head is None: head = c; cur['tables'].append({'columns': c, 'rows': []})
            else: cur['tables'][-1]['rows'].append(c)
        else:
            head = None
            if l.strip() and l.strip() != '```': cur['text'].append(l.strip())
    return out

def parameters():
    w = openpyxl.load_workbook(R + 'docs/Radio_Lab_decoding_status.xlsx', read_only=True)
    keys = ['n', 'network', 'layer', 'parameter', 'source', 'log', 'proof', 'status', 'since']
    found = [dict(zip(keys, r[:9])) for r in list(w['Декодировано'].iter_rows(values_only=True))[1:] if r[0] is not None]
    rows = list(w['Осталось найти'].iter_rows(values_only=True))
    return found, [dict(zip(['n', 'network', 'layer', 'what', 'why', 'where', 'needs', 'state'], r[:8])) for r in rows[1:] if r[0] is not None]

def write(f, v, **k): open(f, 'w', encoding='utf8').write(json.dumps(v, ensure_ascii=False, **k) + '\n')

def main(a):
    text = read(R + 'docs/decoding-reference.md'); found, left = parameters()
    base = {'about': ABOUT, 'sections': sections(text), 'parameters': found, 'open': left}
    write(R + 'docs/decoding-reference.json', base, indent=1)
    print('parameters', len(found), 'sections', len(base['sections']))
    if not a: return
    out = a[0]; layout = next((f for f in a[1:] if f.endswith('.txt.gz')), None); seen_file = R + 'docs/icd-seen.json'
    seen = {int(k, 16): set(v) for k, v in json.loads(read(seen_file)).items()} if os.path.exists(seen_file) else {}
    J = json.load(gzip.open(R + 'docs/icd.json.gz')); known = {int(v['info']['Code'], 16) for v in J.values() if 'info' in v}
    os.environ.setdefault('PYTHONDONTWRITEBYTECODE', '1')
    raws = [f for f in a[1:] if f.endswith('.bin')]
    if raws:
        src = read(os.path.dirname(os.path.abspath(__file__)) + '/survey.py').rsplit('main(sys.argv', 1)[0]
        S = {'__file__': os.path.abspath(__file__), '__name__': 'survey'}; exec(compile(src, 'survey.py', 'exec'), S)
        asset = R + 'assets/stream_seen.txt'; ems = collections.defaultdict(set)
        if os.path.exists(asset):
            for l in read(asset).split('\n'):
                if l.startswith('e '): ems[int(l.split()[1])] |= set(map(int, l.split()[2:]))
        for f in raws:
            C = collections.defaultdict(collections.Counter)
            whole = S['stream'](f); E = collections.defaultdict(collections.Counter)
            for _, i, p in S['em'](whole): E[i][len(p) + 60] += 1
            for i, n in E.items(): ems[i] |= {k for k, m in n.items() if m * 20 >= sum(n.values()) and 16384 <= i < 17408}
            for _, _, c, _, p in S['icd'](whole):
                if c in known and p: C[c][p[0]] += 1
            for c, n in C.items():
                for v, k in n.items():
                    if k * 20 >= sum(n.values()): seen.setdefault(c, set()).add(v)
        write(seen_file, {'%04x' % c: sorted(seen[c]) for c in sorted(seen)})
        with open(asset, 'w') as o:
            for c in sorted(seen): o.write('i %04x %s\n' % (c, ' '.join(map(str, sorted(seen[c])))))
            for i in sorted(ems):
                if ems[i]: o.write('e %d %s\n' % (i, ' '.join(map(str, sorted(ems[i])))))
    java = {f: read(f) for f in glob.glob(R + 'src/dev/hardscan/radio/*.java')}
    used = {int(x, 16) for f, s in java.items() if re.search(r'/(IcdNative|NrNative|NrDetail|IcdVoice)\.java$', f) for x in re.findall(r'\b(0x[0-9a-f]{4})\b', s)} & known
    num = lambda x: int(x) if str(x).strip().lstrip('-').isdigit() else x
    icd = []
    for name, v in J.items():
        if 'info' not in v or 'table' not in v: continue
        code = int(v['info']['Code'], 16); t = v['table']; vers = {}
        def flat(n, depth=0):
            o = []
            if n not in t or depth > 5: return o
            for x in t[n]['Data'].values():
                if len(x) < 6: continue
                f = {'field': str(x[0]).strip(), 'type': str(x[1]).replace('\n', ''), 'count': num(x[2]), 'bit': num(x[3]), 'bits': num(x[4]), 'desc': re.sub(r'\s+', ' ', str(x[5]))}
                if f['type'] in t: f['fields'] = flat(f['type'], depth + 1)
                o.append(f)
            return o
        root = [k for k in t if k.endswith('_Versions')]
        if root:
            rows = [x for x in t[root[0]]['Data'].values() if len(x) > 1 and str(x[0]).isdigit()]
            for x in [x for x in rows if int(x[0]) in seen.get(code, ())] or rows[-1:]: vers[x[0]] = flat(x[1])
        icd.append({'code': '0x%04x' % code, 'name': v['info'].get('Name', name), 'kind': v['info'].get('Type'), 'layer': v['info'].get('Layer'), 'seen_on_mt6897': code in seen, 'read_by_radio_lab': code in used, 'versions': vers})
    icd.sort(key=lambda x: x['code'])
    em = {}
    if layout:
        for l in gzip.open(layout, 'rt', encoding='latin1'):
            m = re.match(r'(MSG_ID_EM_[A-Z0-9_]+)\((\d+)\), (.+), (\d+), (\d+)\s*$', l)
            if m: em.setdefault(int(m[2]), {'id': int(m[2]), 'name': m[1], 'fields': []})['fields'].append([m[3], int(m[4]), int(m[5])])
        read_em = {int(x) for f, s in java.items() if '/Em' in f for x in re.findall(r'\b(16[4-9]\d\d)\b', s)}
        for k, v in em.items(): v['read_by_radio_lab'] = k in read_em
    full = dict(base); full['icd'] = icd; full['em_field'] = ['имя', 'смещение, байт', 'длина, байт']; full['em'] = list(em.values())
    write(out + '/mtk_modem_dictionary.json', full, separators=(',', ':'))
    o = [text[:text.index('## 12. Дальше')].replace('> Словарь ICD целиком — `icd.json.gz`. Смещения EM ниже', 'Рядом лежит `mtk_modem_dictionary.json` — то же для программы, со всеми записями ICD и сообщениями EM. Смещения EM ниже').replace('Словарь ICD целиком — `icd.json.gz`. Смещения EM ниже', '**Рядом лежит `mtk_modem_dictionary.json`** — то же для программы, со всеми записями ICD и сообщениями EM. Смещения EM ниже').rstrip() + '\n']
    o.append('## 12. Параметры по сетям\n\nЧто откуда берётся и чем проверено. «Подтверждено» — сошлось со вторым источником; остальное перед использованием сверяйте сами. Источники `0x1xxxx`/`0x5cxxx` — запись ICD в старой обёртке (раздел 4.3).\n')
    g = collections.OrderedDict()
    for r in found: g.setdefault(esc(r['network']), []).append(r)
    for k, l in g.items():
        o.append('### ' + k + '\n\n| Уровень | Параметр | Источник | Чем проверено | Статус |\n|---|---|---|---|---|')
        o += ['| ' + ' | '.join(esc(r[x]) for x in ('layer', 'parameter', 'source', 'proof', 'status')) + ' |' for r in l]; o.append('')
    o.append('## 13. Список поиска\n\n«Сделано» и «Готово» — решено, остальное — открытые вопросы.\n\n| Параметр | Подробности |\n|---|---|')
    o += ['| ' + esc(r['network']) + ' · ' + esc(r['what']) + ' | ' + ' · '.join(esc(r[x]) for x in ('where', 'needs', 'state') if r.get(x)) + ' |' for r in left]
    o.append('\n## 14. Поля записей ICD, которые читает Радиолаб\n\nСмещение и длина в **битах** от первого байта после версии. Остальные записи — в JSON.\n')
    def emit(fs, pre='', d=0):
        for f in fs:
            if 'eserved' in f['field'] or 'adding' in f['field']: continue
            o.append('| %s%s | %s | %s | %s | %s |' % (pre, esc(f['field']), f['bit'], f['bits'], f['count'], esc(f['desc'])[:260]))
            if f.get('fields') and d < 3: emit(f['fields'], pre + '↳ ', d + 1)
    for x in icd:
        if x['read_by_radio_lab']:
            for v, fs in x['versions'].items():
                o.append('### %s %s · v%s%s\n\n| Поле | Бит | Длина | Кол-во | Описание |\n|---|---|---|---|---|' % (x['code'], x['name'], v, '' if x['seen_on_mt6897'] else ' (в записях не встречалась)')); emit(fs); o.append('')
    o.append('## 15. Встреченные записи ICD, которые Радиолаб не читает\n\nПричины — в `docs/SEARCH_LOG.md` репозитория.\n\n| Код | Имя | Версии |\n|---|---|---|')
    o += ['| %s | %s | %s |' % (x['code'], x['name'], ', '.join(map(str, sorted(seen[int(x['code'], 16)])))) for x in icd if x['seen_on_mt6897'] and not x['read_by_radio_lab']]
    if em:
        o.append('\n## 16. Сообщения EM, которые читает Радиолаб\n\nПолные раскладки всех %d сообщений — в JSON.\n\n| ID | Имя | Длина данных, байт |\n|---|---|---|' % len(em))
        o += ['| %d | %s | до %d |' % (k, v['name'], max(x[1] + x[2] for x in v['fields'])) for k, v in em.items() if v['read_by_radio_lab']]
    open(out + '/Spravochnik_modem_MTK.md', 'w', encoding='utf8').write('\n'.join(o) + '\n')
    print('icd', len(icd), 'met', len(seen), 'read', len(used), 'em', len(em))
main(sys.argv[1:])
