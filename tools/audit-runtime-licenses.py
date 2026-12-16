#!/usr/bin/env python3
"""Inventory resolved release artifacts and preserve their licence evidence.

Resolve with tools/export-runtime-licenses.gradle first. Network is opt-in:
  python3 tools/audit-runtime-licenses.py --download-sources
This inventories the resolved runtime closure, not proof that every class is used.
Gecko's Java sources JAR is deliberately not presented as complete engine source.
"""
import argparse
from concurrent.futures import ThreadPoolExecutor
import hashlib
import io
import json
import os
from pathlib import Path
import re
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen
from xml.etree import ElementTree as ET
from zipfile import ZipFile, BadZipFile

ROOT = Path(__file__).resolve().parents[1]
CACHE = Path(os.environ.get('GRADLE_USER_HOME', Path.home() / '.gradle')) / 'caches/modules-2/files-2.1'
NS = {'m': 'http://maven.apache.org/POM/4.0.0'}
NOTICE = re.compile(r'(?:^|/)(?:LICENSE|NOTICE|COPYING|COPYRIGHT)(?:[._-]|$)', re.I)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def coordinate(a):
    return ':'.join(a[k] for k in ('group', 'name', 'version'))


def cached_pom(group, name, version):
    paths = list((CACHE / group / name / version).rglob('*.pom'))
    if len(paths) == 1:
        return paths[0]
    # Gradle's cache cleanup can drop a POM while keeping the jar. The copy saved by an earlier
    # audit is the same file, kept in the repository.
    saved = ROOT / 'legal/evidence/runtime' / ('__'.join((group, name, version)) + '.pom')
    if not paths and saved.is_file():
        return saved
    raise ValueError(f'Expected one cached POM: {group}:{name}:{version}')


def pom_licenses(group, name, version, evidence, seen=None):
    key = (group, name, version)
    seen = set() if seen is None else seen
    if key in seen:
        raise ValueError('POM parent cycle')
    seen.add(key)
    path = cached_pom(*key)
    data = path.read_bytes()
    destination = evidence / ('__'.join(key) + '.pom')
    destination.write_bytes(data)
    tree = ET.fromstring(data)
    rows = [{'name': x.findtext('m:name', '', NS), 'url': x.findtext('m:url', '', NS)}
            for x in tree.findall('m:licenses/m:license', NS)]
    if rows:
        return rows, ':'.join(key), sha(data)
    parent = tree.find('m:parent', NS)
    if parent is None:
        raise ValueError('No licence or parent in ' + ':'.join(key))
    return pom_licenses(*(parent.findtext('m:' + x, '', NS)
                          for x in ('groupId', 'artifactId', 'version')), evidence, seen)


def source_url(a):
    base = ('https://dl.google.com/dl/android/maven2/' if a['group'].startswith('androidx.')
            else 'https://repo.maven.apache.org/maven2/')
    return base + a['group'].replace('.', '/') + '/' + a['name'] + '/' + a['version'] + '/' + a['name'] + '-' + a['version'] + '-sources.jar'


def engine_receipt(version):
    """The source receipt tools/preserve-engine-source.py wrote for this engine build, if any."""
    for path in sorted((ROOT / 'legal/evidence/mozilla').glob('*/source-mirror.json')):
        receipt = json.loads(path.read_text())
        if receipt.get('engine') == version:
            return receipt
    return None


def receipt_revisions(receipt):
    """Older receipts name one hg revision; newer ones list the engine's git and hg revisions."""
    return receipt.get('expected_revisions') or [receipt['expected_gecko_hg_revision']]


def preserve_sources(a, download):
    if a['group'] == 'org.mozilla.geckoview':
        source = engine_receipt(a['version'])
        if source:
            with ZipFile(a['file']) as aar, ZipFile(io.BytesIO(aar.read('assets/omni.ja'))) as omni:
                build = omni.read('chrome/toolkit/content/global/buildconfig.html').decode()
            if source['exact_revision_match'] and any(r in build for r in receipt_revisions(source)) and (ROOT / source['file']).exists():
                return {'status': 'full engine source preserved; exact revision verified',
                        **{k: source[k] for k in ('url', 'file', 'sha512', 'bytes')}}
        return {'status': 'see exact engine revision and source availability document'}
    target = ROOT / 'legal/sources' / (coordinate(a).replace(':', '__') + '-sources.jar')
    url = source_url(a)
    if not target.exists() and download:
        try:
            with urlopen(Request(url, headers={'User-Agent': 'Allowlist-License-Review'}), timeout=30) as response:
                data = response.read(32 * 1024 * 1024 + 1)
            if len(data) > 32 * 1024 * 1024:
                raise ValueError('Sources JAR exceeds 32 MiB')
            with ZipFile(io.BytesIO(data)) as z:
                if z.testzip() is not None:
                    raise ValueError('Corrupt sources JAR')
            target.write_bytes(data)
        except (HTTPError, URLError, TimeoutError, ValueError, BadZipFile) as error:
            if (a['group'], a['name'], a['version']) == ('com.google.guava', 'listenablefuture', '9999.0-empty-to-avoid-conflict-with-guava'):
                with ZipFile(a['file']) as archive:
                    if all(n.startswith('META-INF/') for n in archive.namelist()):
                        return {'url': url, 'status': 'metadata-only artifact; no compiled code', 'upstream_sources_result': str(error)}
            return {'url': url, 'status': 'unavailable', 'error': str(error)}
    if target.exists():
        data = target.read_bytes()
        return {'url': url, 'status': 'preserved', 'file': str(target.relative_to(ROOT)), 'sha256': sha(data), 'bytes': len(data)}
    if (a['group'], a['name'], a['version']) == ('com.google.guava', 'listenablefuture', '9999.0-empty-to-avoid-conflict-with-guava'):
        with ZipFile(a['file']) as archive:
            if all(n.startswith('META-INF/') for n in archive.namelist()):
                return {'url': url, 'status': 'metadata-only artifact; no compiled code'}
    return {'url': url, 'status': 'not downloaded'}


def notices_in(path):
    result = []
    with ZipFile(path) as z:
        for name in z.namelist():
            if NOTICE.search(name) and not name.endswith('/'):
                result.append((name, z.read(name)))
        if 'classes.jar' in z.namelist():
            with ZipFile(io.BytesIO(z.read('classes.jar'))) as nested:
                result += [('classes.jar!' + n, nested.read(n)) for n in nested.namelist()
                           if NOTICE.search(n) and not n.endswith('/')]
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--input', type=Path, default=ROOT / 'build/license-inputs.json')
    parser.add_argument('--download-sources', action='store_true')
    args = parser.parse_args()
    raw = json.loads(args.input.read_text())
    evidence = ROOT / 'legal/evidence/runtime'
    evidence.mkdir(parents=True, exist_ok=True)
    (ROOT / 'legal/sources').mkdir(parents=True, exist_ok=True)
    artifacts = sorted(raw['artifacts'], key=coordinate)
    with ThreadPoolExecutor(max_workers=6) as pool:
        sources = list(pool.map(lambda a: preserve_sources(a, args.download_sources), artifacts))
    rows, texts = [], {}
    apache_text = evidence / 'Apache-2.0.txt'
    if not apache_text.exists():
        raise ValueError('Preserve a complete upstream Apache-2.0.txt in legal/evidence/runtime first')
    apache_data = apache_text.read_bytes()
    texts[sha(apache_data)] = {'paths': ['Shared Apache 2.0 licence'], 'text': apache_data.decode('utf-8')}
    for a, source in zip(artifacts, sources):
        path = Path(a['file'])
        licenses, inherited_from, pom_sha = pom_licenses(a['group'], a['name'], a['version'], evidence)
        spdx = ('MPL-2.0' if a['group'] == 'org.mozilla.geckoview'
                else 'Apache-2.0' if all('apache' in x['name'].lower() for x in licenses) else 'REVIEW_REQUIRED')
        row = {k: a[k] for k in ('group', 'name', 'version', 'classifier', 'type')}
        row.update(coordinate=coordinate(a), artifact=path.name, sha256=sha(path.read_bytes()),
                   declared_licenses=licenses, declared_spdx=spdx, license_pom=inherited_from,
                   license_pom_sha256=pom_sha, sources=source)
        embedded = notices_in(path)
        if source.get('status') == 'preserved':
            embedded += [('sources.jar!' + name, data) for name, data in notices_in(ROOT / source['file'])]
        row['preserved_notices'] = []
        for name, data in embedded:
            digest = sha(data)
            row['preserved_notices'].append({'path': name, 'sha256': digest})
            texts.setdefault(digest, {'paths': [], 'text': data.decode('utf-8', errors='replace')})
            texts[digest]['paths'].append(coordinate(a) + ' / ' + name)
        rows.append(row)
    if any(a['declared_spdx'] == 'REVIEW_REQUIRED' for a in rows):
        raise ValueError('An artifact has an unclassified declared licence; review before generation')
    build = (ROOT / 'app/build.gradle.kts').read_text()
    result = {'review_date': '2026-11-20', 'scope': 'resolved releaseRuntimeClasspath; declarations are not a complete nested-code licence audit',
              'app_version': re.search(r'versionName\s*=\s*"([^"]+)"', build).group(1),
              'configuration': raw['configuration'], 'artifacts': rows, 'dependencies': raw['dependencies'],
              'engine_nested_license_warning': 'GeckoView includes separate LGPL libraries and other code; preserve complete engine notices and satisfy the corresponding source/relinking requirements.'}
    (ROOT / 'legal/runtime-inventory.json').write_text(json.dumps(result, indent=2) + '\n')
    md = ['# Runtime dependency inventory', '', '20 November 2026. Resolved production runtime inputs; not a claim that every class survives packaging.', '',
          'GeckoView has additional nested licences, including LGPL. Its Maven MPL declaration is not the licence of every bundled component.', '',
          '| Artifact | POM licence | Licence metadata source | Source archive |', '|---|---|---|---|']
    for row in rows:
        status = row['sources']['status']
        md.append(f"| `{row['coordinate']}` | {row['declared_spdx']} | `{row['license_pom']}` | {status} |")
    md += ['', 'Exact artifact/source/POM SHA-256 values and dependency edges are in `runtime-inventory.json`.',
           'JUnit, Gradle, the Android Gradle Plugin and test tooling are not part of this runtime closure.',
           'The empty listenablefuture compatibility artifact may not publish a source archive; inspect its actual class contents.']
    (ROOT / 'legal/RUNTIME-DEPENDENCIES.md').write_text('\n'.join(md) + '\n')
    notice = ['Additional production runtime dependency notices', '',
              'This inventory supplements the complete Mozilla engine notices. These dependencies retain their own licences.',
              'Maven licence declarations do not replace notices for code nested within the engine.', '']
    for row in rows:
        notice += [row['coordinate'], 'Declared licence: ' + row['declared_spdx'], 'Source: ' + row['sources'].get('url', 'See engine source availability notice.'), '']
    for digest, blob in texts.items():
        notice += ['=' * 60, '\n'.join(blob['paths']), 'Evidence SHA-256: ' + digest, '', blob['text'], '']
    (ROOT / 'app/src/main/assets/notices/runtime-dependencies.txt').write_text('\n'.join(notice))
    statuses = {}
    for s in sources:
        statuses[s['status']] = statuses.get(s['status'], 0) + 1
    print(f'Inventoried {len(rows)} artifacts; source status: {statuses}; preserved {len(texts)} distinct notice texts.')


if __name__ == '__main__':
    main()
