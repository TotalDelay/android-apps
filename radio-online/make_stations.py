#!/usr/bin/env python3
"""Builds app/src/main/assets/stations.json from the PC radio's saved lists
(~/Modularity/data/radio/world.json plus every countries/*.json). Run again to refresh."""
import glob, json, os
base = os.path.expanduser('~/Modularity/data/radio')
src = json.load(open(f'{base}/world.json'))['stations']
for f in sorted(glob.glob(f'{base}/countries/*.json')):
    d = json.load(open(f))
    src += d['stations'] if isinstance(d, dict) else d
out, seen = [], set()
for s in src:
    url = (s.get('url') or '').strip()
    if not url or url in seen: continue
    seen.add(url)
    fav = s.get('favicon') or ''
    la, lo = s.get('latitude'), s.get('longitude')
    geo = [round(la, 2), round(lo, 2)] if la is not None and lo is not None else []
    out.append([s['name'].strip(), url, s.get('country', ''), s.get('countryCode', ''),
                ','.join((s.get('tags') or '').split(',')[:6])[:80], fav if len(fav) < 160 else '',
                s.get('votes', 0), s.get('clicks', 0)] + geo)
t = json.dumps(out, ensure_ascii=False, separators=(',', ':'))
open(os.path.join(os.path.dirname(os.path.abspath(__file__)), 'app/src/main/assets/stations.json'), 'w').write(t)
print(len(out), 'stations,', len(t.encode()), 'bytes')
