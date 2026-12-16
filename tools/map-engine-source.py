#!/usr/bin/env python3
"""Find the Mozilla source release for the pinned GeckoView, when that can be proven automatically.

Run after tools/refresh-engine-notices.py (which records the engine's own git commit in
app/src/main/assets/notices/geckoview.txt). It succeeds only in the simple case: a Firefox
release whose desktop tag (FIREFOX_x_RELEASE) and Android tag (FIREFOX-ANDROID_x_RELEASE) both
point at that exact commit, so Mozilla's official source tarball for that release is the
engine's exact source. Lando (Mozilla's hg/git mapping service) gives the matching hg revision,
which the tarball's sourcestamp.txt names.

It then saves the evidence under legal/evidence/mozilla/<release>/ and adds the version to
legal/engine-source-mappings.json, which tools/preserve-engine-source.py reads.

Anything else (the Android build carries extra commits, as 162.0 did, or no tag matches) exits
with status 3: a person reviews it and adds the version to VERSIONS in
tools/preserve-engine-source.py by hand.

    python3 tools/map-engine-source.py            exit 0: mapped (or already mapped); 3: needs a person
"""
import json
import re
import sys
from pathlib import Path
from urllib.request import Request, urlopen

root = Path(__file__).resolve().parents[1]
MAPPINGS = root / 'legal/engine-source-mappings.json'
UA = {'User-Agent': 'Allowlist-License-Review'}


def get(url, timeout=30):
    with urlopen(Request(url, headers=UA), timeout=timeout) as r:
        return r.read()


def needs_person(why):
    print('Needs a person: ' + why)
    sys.exit(3)


pinned = re.search(r'org\.mozilla\.geckoview:geckoview:([0-9.]+)',
                   (root / 'app/build.gradle.kts').read_text()).group(1)
script = (root / 'tools/preserve-engine-source.py').read_text()
mappings = json.loads(MAPPINGS.read_text()) if MAPPINGS.exists() else {}
if f"'{pinned}'" in script or pinned in mappings:
    print(f'GeckoView {pinned} is already mapped.')
    sys.exit(0)

notice = (root / 'app/src/main/assets/notices/geckoview.txt').read_text()
if not notice.startswith(f'GeckoView {pinned}\n'):
    needs_person('geckoview.txt is not for the pinned engine; run tools/refresh-engine-notices.py first.')
commit = re.search(r'github\.com/mozilla-firefox/firefox/commit/([0-9a-f]{40})', notice)
if not commit:
    needs_person('geckoview.txt names no git commit for the engine.')
commit = commit.group(1)
major = pinned.split('.')[0]


def tag_commit(tag):
    """The commit a tag points at, or None if there's no such tag."""
    try:
        ref = json.loads(get(f'https://api.github.com/repos/mozilla-firefox/firefox/git/ref/tags/{tag}'))
    except Exception:
        return None
    obj = ref['object']
    if obj['type'] == 'tag':   # an annotated tag: follow it to its commit
        obj = json.loads(get(obj['url']))['object']
    return obj['sha'] if obj['type'] == 'commit' else None


# Candidate releases: what Mozilla currently ships, plus x.0 and the first few dot releases.
candidates = []
try:
    candidates.append(json.loads(get('https://product-details.mozilla.org/1.0/mobile_versions.json'))['version'])
    candidates.append(json.loads(get('https://product-details.mozilla.org/1.0/firefox_versions.json'))['LATEST_FIREFOX_VERSION'])
except Exception:
    pass
candidates += [f'{major}.0'] + [f'{major}.0.{n}' for n in range(1, 6)]
release = None
for r in dict.fromkeys(c for c in candidates if c.split('.')[0] == major):
    t = r.replace('.', '_')
    if tag_commit(f'FIREFOX-ANDROID_{t}_RELEASE') == commit and tag_commit(f'FIREFOX_{t}_RELEASE') == commit:
        release = r
        break
if release is None:
    needs_person(f'no Firefox {major} release has both its desktop and Android tags at the engine commit {commit[:8]}.')

lando = json.loads(get(f'https://lando.moz.tools/api/git2hg/firefox/{commit}'))
if lando.get('git_hash') != commit or not re.fullmatch(r'[0-9a-f]{40}', lando.get('hg_hash', '')):
    needs_person(f'Lando gave no hg revision for {commit[:8]}.')
sums = get(f'https://archive.mozilla.org/pub/firefox/releases/{release}/SHA512SUMS', timeout=60).decode()
if not any(l.split()[-1] == f'source/firefox-{release}.source.tar.xz' for l in sums.splitlines() if l.strip()):
    needs_person(f'Mozilla lists no source tarball for Firefox {release}.')

evidence = root / 'legal/evidence/mozilla' / release
evidence.mkdir(parents=True, exist_ok=True)
(evidence / 'SHA512SUMS').write_text(sums)
(evidence / 'hg2git-lando.json').write_text(json.dumps(lando) + '\n')
mappings[pinned] = {
    'release': release,
    'sums': f'legal/evidence/mozilla/{release}/SHA512SUMS',
    'evidence': f'legal/evidence/mozilla/{release}',
    'revisions': [commit, lando['hg_hash']],
    'how': f'tools/map-engine-source.py: tags FIREFOX_{release.replace(".", "_")}_RELEASE and '
           f'FIREFOX-ANDROID_{release.replace(".", "_")}_RELEASE both at the engine commit; hg from Lando',
}
MAPPINGS.write_text(json.dumps(mappings, indent=2) + '\n')
print(f'Mapped GeckoView {pinned} to Firefox {release} (git {commit[:8]}, hg {lando["hg_hash"][:8]}).')
