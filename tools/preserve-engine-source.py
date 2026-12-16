#!/usr/bin/env python3
"""Preserve and verify the exact Mozilla source for the pinned GeckoView engine.

Each engine version is listed by hand below, after review, with its Firefox release, the
official checksum list saved under legal/evidence/mozilla/ and the source revisions the engine
itself reports (the git commit in the bundled engine's build configuration, as recorded in
app/src/main/assets/notices/geckoview.txt, and Mozilla's older hg revision where known).
A version that isn't listed stops the script: review and add its mapping rather than silently
reusing another version's sources.

It downloads the release's source archive into legal/sources/ (kept out of Git; capped at
1 GiB), checks it against Mozilla's SHA-512, and reads the revision metadata inside it without
unpacking the source tree. A revision that doesn't match the engine stops the script: keep that
as an unresolved release gate.
"""
from urllib.request import Request, urlopen
from pathlib import Path
import hashlib, json, re, tarfile

root = Path(__file__).resolve().parents[1]

VERSIONS = {
    '160.0.20261104181552': {
        'release': '160.0',
        'sums': 'legal/evidence/mozilla/SHA512SUMS',
        'evidence': 'legal/evidence/mozilla',
        'revisions': ['d84e7a6936554efe26097d9d9b24a0e11330e630',   # hg
                      '2887d9de1f69c0e9776413da80e7ba0d1225dd9b'],  # git
    },
    '161.0.20261118180411': {
        'release': '161.0',
        'sums': 'legal/evidence/mozilla/161.0/SHA512SUMS',          # fetched 24 Nov 2026
        'evidence': 'legal/evidence/mozilla/161.0',
        # git, from the engine; hg, from the archive's sourcestamp.txt (build 20261118180411).
        # Mozilla's Lando hg2git service maps one to the other: evidence/mozilla/161.0/hg2git-lando.json
        'revisions': ['9c70d5d48c866afc2e581d6b7ff6de98a1371d99',
                      'b00bde68873aedb80bea5c3ff8eba8344b50d3b4'],
    },
    # Firefox 161.0.1 build1 (buildID 20261130185826, fetched 2 Dec 2026): its buildinfo
    # (evidence/mozilla/161.0.1/firefox-161.0.1-buildinfo.json) gives hg 7a5e357c, and Lando maps
    # that to the engine's git commit 33d56988 (evidence/mozilla/161.0.1/hg2git-lando.json).
    '161.0.20261130185826': {
        'release': '161.0.1',
        'sums': 'legal/evidence/mozilla/161.0.1/SHA512SUMS',        # fetched 2 Dec 2026
        'evidence': 'legal/evidence/mozilla/161.0.1',
        'revisions': ['33d569888c777e03a147c8318550602589eca55d',
                      '7a5e357cc05ed44e67d9b67ab2b68a53af1df835'],
    },
    # Firefox for Android 162.0 build2 (tag FIREFOX-ANDROID_162_0_RELEASE, fetched 8 Dec 2026): the
    # engine reports git 28eab01a, which Lando maps to hg 9fa68de0 (evidence/mozilla/162.0/
    # hg2git-lando.json). That is desktop 162.0 (hg 5edea51b, its buildinfo saved beside it) plus one
    # Firefox-for-Android commit (evidence/mozilla/162.0/hg-revision.json), so Mozilla's 162.0 source
    # tarball isn't this exact revision. The exact one is kept from Mozilla's GitHub repository: the
    # archive names its commit in its header (checked below). Mozilla publishes no checksum for such
    # an archive, so its SHA-512 is recorded in source-mirror.json when it's first preserved.
    '162.0.20261204170453': {
        'release': '162.0',
        'archive': 'https://codeload.github.com/mozilla-firefox/firefox/tar.gz/28eab01ab96ba4885f9f693a946bf027b7d15658',
        'name': 'firefox-162.0-android-build2-28eab01a.source.tar.gz',
        'evidence': 'legal/evidence/mozilla/162.0',
        'revisions': ['28eab01ab96ba4885f9f693a946bf027b7d15658',
                      '9fa68de01c402c443a7c85fd9b4d5f6ca3405a07'],
    },
    # Firefox 162.0.1 build1 (fetched 15 Dec 2026): tags FIREFOX_162_0_1_RELEASE and
    # FIREFOX-ANDROID_162_0_1_RELEASE both point at git ce6adfe3, the commit the engine reports, so
    # Mozilla's 162.0.1 source tarball is this exact revision. Its sourcestamp.txt (build
    # 20261214154921, the engine's) names hg fdd738b6, which Lando maps to ce6adfe3
    # (evidence/mozilla/162.0.1/hg2git-lando.json).
    '162.0.20261214154921': {
        'release': '162.0.1',
        'sums': 'legal/evidence/mozilla/162.0.1/SHA512SUMS',        # fetched 15 Dec 2026
        'evidence': 'legal/evidence/mozilla/162.0.1',
        'revisions': ['ce6adfe35a9021167733ceda961c17a59df8928b',
                      'fdd738b6e67272b321ff9d63b5fe032badd32d90'],
    },
}

# Versions mapped automatically by tools/map-engine-source.py (the simple case only).
# A hand-reviewed entry above wins over an automatic one.
auto = root / 'legal/engine-source-mappings.json'
if auto.exists():
    for k, m in json.loads(auto.read_text()).items():
        VERSIONS.setdefault(k, m)

pinned = re.search(r'org\.mozilla\.geckoview:geckoview:([0-9.]+)', (root / 'app/build.gradle.kts').read_text()).group(1)
if pinned not in VERSIONS:
    raise SystemExit(f'Engine {pinned} has no reviewed source mapping: add it to VERSIONS first.')
v = VERSIONS[pinned]
release = v['release']
evidence = root / v['evidence']
if 'archive' in v:
    # A repository archive at the exact revision: no official checksum; its own is recorded once.
    name, url = v['name'], v['archive']
    recorded = evidence / 'source-mirror.json'
    previous = json.loads(recorded.read_text()) if recorded.exists() else {}
    expected = previous.get('sha512') if previous.get('file', '').endswith(name) else None
    sums_url = 'none published: SHA-512 computed when first preserved'
    cap = 2 * 1024 * 1024 * 1024        # gzip, not xz: larger than Mozilla's own tarballs
else:
    name = f'firefox-{release}.source.tar.xz'
    relative = 'source/' + name
    url = f'https://archive.mozilla.org/pub/firefox/releases/{release}/{relative}'
    sums_url = f'https://archive.mozilla.org/pub/firefox/releases/{release}/SHA512SUMS'
    expected = next(l.split()[0] for l in (root / v['sums']).read_text().splitlines() if l.split()[-1] == relative)
    cap = 1024 * 1024 * 1024
evidence.mkdir(parents=True, exist_ok=True)

out = root / 'legal/sources' / name
out.parent.mkdir(parents=True, exist_ok=True)
partial = out.with_suffix(out.suffix + '.partial')
if not out.exists():
    digest, size = hashlib.sha512(), 0
    with urlopen(Request(url, headers={'User-Agent': 'Allowlist-License-Review'}), timeout=40) as r, partial.open('wb') as f:
        while True:
            chunk = r.read(4 * 1024 * 1024)
            if not chunk:
                break
            size += len(chunk)
            if size > cap:
                raise RuntimeError(f'Source archive exceeded the {cap >> 30} GiB safety cap')
            digest.update(chunk); f.write(chunk)
    if expected is None:
        expected = digest.hexdigest()
    if digest.hexdigest() != expected:
        raise RuntimeError('Mozilla SHA-512 mismatch; partial file retained for inspection')
    partial.replace(out)
else:
    digest = hashlib.sha512()
    with out.open('rb') as f:
        for chunk in iter(lambda: f.read(4 * 1024 * 1024), b''):
            digest.update(chunk)
    if expected is None:
        expected = digest.hexdigest()
    if digest.hexdigest() != expected:
        raise RuntimeError('Existing archive checksum mismatch')
print(f'Mozilla source archive for {release} preserved; ' +
      ('SHA-512 recorded.' if 'archive' in v else 'official SHA-512 matches.'), flush=True)

# Read revision metadata without unpacking the source tree onto disk.
metadata = {}
with tarfile.open(out, mode='r|xz' if out.name.endswith('.xz') else 'r|gz') as archive:
    for item in archive:
        # A git archive (GitHub's) names its commit in the first, global header.
        commit = archive.pax_headers.get('comment')
        if commit and 'git-archive-commit' not in metadata:
            metadata['git-archive-commit'] = commit
            (evidence / 'git-archive-commit.txt').write_text(commit + '\n')
            if commit in v['revisions']:
                break
        if item.isfile() and (item.name.endswith('/.hg_archival.txt') or item.name.endswith('/sourcestamp.txt')):
            s = archive.extractfile(item).read(64 * 1024).decode()
            metadata[item.name] = s
            (evidence / Path(item.name).name).write_text(s)
            if any(rev in s for rev in v['revisions']):
                break
match = any(rev in s for s in metadata.values() for rev in v['revisions'])
report = {'engine': pinned, 'url': url, 'file': str(out.relative_to(root)), 'bytes': out.stat().st_size,
          'sha512': expected, 'checksum_source': sums_url, 'embedded_revision_metadata': metadata,
          'expected_revisions': v['revisions'], 'exact_revision_match': match}
(evidence / 'source-mirror.json').write_text(json.dumps(report, indent=2) + '\n')
print('Source revision match:', match, json.dumps(metadata), flush=True)
if not match:
    raise RuntimeError('Archive source revision not verified against the engine; keep this as an unresolved release gate')
