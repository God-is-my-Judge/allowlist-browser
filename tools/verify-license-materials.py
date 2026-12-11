#!/usr/bin/env python3
"""Check notice coverage and exact artifact/source integrity without network access."""
import argparse
import hashlib
import io
import json
from pathlib import Path
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]


def digest(path, algorithm='sha256'):
    h = hashlib.new(algorithm)
    with path.open('rb') as f:
        for chunk in iter(lambda: f.read(4 * 1024 * 1024), b''):
            h.update(chunk)
    return h.hexdigest()


def require(condition, message):
    if not condition:
        raise SystemExit('FAILED: ' + message)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--input', type=Path, default=ROOT / 'build/license-inputs.json')
    parser.add_argument('--verify-sources', action='store_true', help='Also hash the full engine archive and source JARs')
    args = parser.parse_args()
    inputs = json.loads(args.input.read_text())
    inventory = json.loads((ROOT / 'legal/runtime-inventory.json').read_text())
    actual = {':'.join(a[k] for k in ('group', 'name', 'version')): a for a in inputs['artifacts']}
    rows = {a['coordinate']: a for a in inventory['artifacts']}
    require(actual.keys() == rows.keys(), 'resolved runtime closure differs from inventory')
    require(not any(d['selected'] == 'UNRESOLVED' for d in inputs['dependencies']), 'unresolved dependency')
    notices = (ROOT / 'app/src/main/assets/notices/geckoview.txt').read_text()
    require('Additional bundled engine notice: chrome/toolkit/content/global/license.html' not in notices,
            'main engine page must not be appended again as raw HTML')
    # Every licence file the pinned engine bundles (PDF fonts and the like change between releases:
    # 162 dropped Foxit's and added Arimo's, Noto's, Tinos's and Unicode's).
    engine_key = next(k for k in actual if k.startswith('org.mozilla.geckoview:geckoview:'))
    with ZipFile(actual[engine_key]['file']) as aar, ZipFile(io.BytesIO(aar.read('assets/omni.ja'))) as omni:
        companions = [n for n in omni.namelist() if Path(n).name.startswith('LICENSE')]
    require(companions, 'no licence files found in the engine')
    for name in companions:
        require('Additional bundled engine notice: ' + name in notices, 'missing engine companion notice ' + name)
    checked_sources = 0
    for key, row in rows.items():
        require(digest(Path(actual[key]['file'])) == row['sha256'], 'artifact changed: ' + key)
        require(key in notices, 'runtime component missing from readable notices: ' + key)
        require(row['declared_spdx'] in ('Apache-2.0', 'MPL-2.0'), 'unreviewed declared licence: ' + key)
        pom = ROOT / 'legal/evidence/runtime' / (row['license_pom'].replace(':', '__') + '.pom')
        require(pom.exists() and digest(pom) == row['license_pom_sha256'], 'licence POM evidence mismatch: ' + key)
        source = row['sources']
        if source['status'] == 'metadata-only artifact; no compiled code':
            with ZipFile(actual[key]['file']) as archive:
                require(all(n.startswith('META-INF/') for n in archive.namelist()), 'compatibility artifact unexpectedly has payload')
            continue
        require(source['status'] in ('preserved', 'full engine source preserved; exact revision verified'), 'source gap: ' + key)
        path = ROOT / source['file']
        require(path.exists(), 'source file absent: ' + key)
        if args.verify_sources:
            if 'sha512' in source:
                require(digest(path, 'sha512') == source['sha512'], 'engine source checksum mismatch')
            else:
                require(digest(path) == source['sha256'], 'source checksum mismatch: ' + key)
                with ZipFile(path) as archive:
                    require(archive.testzip() is None, 'source archive corrupt: ' + key)
            checked_sources += 1
    # The receipt for the engine actually pinned, never an earlier build's.
    engine = next(r for r in rows.values() if r['group'] == 'org.mozilla.geckoview' and r['name'] == 'geckoview')
    receipts = [json.loads(p.read_text()) for p in sorted((ROOT / 'legal/evidence/mozilla').glob('*/source-mirror.json'))]
    receipt = next((r for r in receipts if r.get('engine') == engine['version']), None)
    require(receipt is not None, 'no source receipt for engine ' + engine['version'])
    require(receipt['exact_revision_match'], 'source revision mapping not verified')
    revisions = receipt.get('expected_revisions') or [receipt['expected_gecko_hg_revision']]
    embedded = '\n'.join(receipt['embedded_revision_metadata'].values())
    require(any(r in embedded for r in revisions), 'source receipt revision mismatch')
    require(engine['sources'].get('sha512') == receipt['sha512'], 'engine inventory and source receipt disagree')
    require(any(r in notices for r in revisions), 'engine notice does not name the receipt revision')
    print(f'OK: {len(rows)} runtime artifacts, POM provenance, readable notice coverage, {len(companions)} engine companion notices and source revision mapping.')
    if args.verify_sources:
        print(f'OK: {checked_sources} source archives verified, including the full engine; metadata-only compatibility JAR accounted for.')
    print('This verifies prepared materials, not public hosting, legal clearance or an engine rebuild.')


if __name__ == '__main__':
    main()
