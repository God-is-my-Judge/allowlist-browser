#!/usr/bin/env python3
"""Extract notices and exact source revision from the pinned, cached GeckoView AAR.
Run after changing GeckoView, before packaging: python3 tools/refresh-engine-notices.py
No network requests. Does not modify or relicense the engine.
"""
from pathlib import Path
from zipfile import ZipFile
from html.parser import HTMLParser
import io
import hashlib
import json
import os
import re

root = Path(__file__).resolve().parents[1]
version = re.search(r'org.mozilla.geckoview:geckoview:([0-9.]+)',
                    (root / 'app/build.gradle.kts').read_text()).group(1)
cache = Path(os.environ.get('GRADLE_USER_HOME', Path.home() / '.gradle'))
artifacts = list((cache / 'caches/modules-2/files-2.1/org.mozilla.geckoview/geckoview' / version).rglob('*.aar'))
if len(artifacts) != 1:
    raise SystemExit('Resolve the pinned GeckoView dependency first; expected one cached AAR.')

class PlainText(HTMLParser):
    def __init__(self):
        super().__init__()
        self.parts = []
        self.sections = []
        self.paragraph_start = None
        self.preformatted = False
        self.skip = 0
        self.links = []

    def end_paragraph(self):
        if self.paragraph_start is not None:
            paragraph = ''.join(self.parts[self.paragraph_start:])
            self.parts[self.paragraph_start:] = [re.sub(r'[ \t\r\n\f]+', ' ', paragraph).strip(' ')]
            self.paragraph_start = None

    def finish_section(self):
        self.end_paragraph()
        section = ''.join(self.parts)
        if not self.preformatted:
            section = re.sub(r'\n[ \t]*\n(?:[ \t]*\n)+', '\n\n', section).strip('\n \t')
        self.sections.append(section)
        self.parts.clear()

    def text(self):
        self.finish_section()
        return '\n\n'.join(section for section in self.sections if section).strip()

    def handle_starttag(self, tag, attrs):
        if tag in ('script', 'style'):
            self.skip += 1
        if self.skip:
            return
        if self.preformatted:
            if tag == 'br':
                self.parts.append('\n')
            return
        if tag == 'pre':
            self.finish_section()
            self.preformatted = True
        elif tag in ('p', 'div', 'h1', 'h2', 'h3', 'li', 'br'):
            in_paragraph = self.paragraph_start is not None
            self.end_paragraph()
            self.parts.append('\n')
            if tag == 'p' or (tag == 'br' and in_paragraph):
                self.paragraph_start = len(self.parts)
        if tag == 'a':
            self.links.append(dict(attrs).get('href', ''))
    def handle_endtag(self, tag):
        if tag in ('script', 'style'):
            self.skip -= 1
        if self.skip:
            return
        # A stray closing tag inside a verbatim notice must not add a hard break.
        if self.preformatted and tag != 'pre':
            return
        if tag == 'pre':
            self.finish_section()
            self.preformatted = False
        elif tag in ('p', 'div', 'h1', 'h2', 'h3', 'li'):
            self.end_paragraph()
            self.parts.append('\n')
        if tag == 'a' and self.links:
            href = self.links.pop()
            if href.startswith(('https://', 'http://')):
                self.parts.append(' [' + href + ']')
    def handle_data(self, data):
        if not self.skip:
            self.parts.append(data)

with ZipFile(artifacts[0]) as aar, ZipFile(io.BytesIO(aar.read('assets/omni.ja'))) as omni:
    build = omni.read('chrome/toolkit/content/global/buildconfig.html').decode()
    source = re.search(r'https://github.com/mozilla-firefox/firefox/commit/[0-9a-f]+', build).group()
    parser = PlainText()
    parser.feed(omni.read('chrome/toolkit/content/global/license.html').decode())
    text = parser.text()
    # PDF.js ships additional font/CMap notices inside the engine archive.
    # Keep their original contents rather than assuming the main page replaces them.
    for name in sorted(omni.namelist()):
        if name != 'chrome/toolkit/content/global/license.html' and re.search(r'(?:^|/)(?:LICENSE|NOTICE|COPYING|COPYRIGHT)(?:[._-]|$)', name, re.I) and not name.endswith('/'):
            text += '\n\nAdditional bundled engine notice: ' + name + '\n\n' + omni.read(name).decode('utf-8')
header = (f'GeckoView {version}\n\nUnmodified Mozilla engine. Source for this exact build:\n{source}\n\n'
          'MPL 2.0: https://www.mozilla.org/MPL/2.0/\n\n'
          'The engine contains components under additional licences, including LGPL 2.1. '
          'The MPL declaration is not a licence for every bundled component. '
          'Preserve the complete notices below and the corresponding source/replacement rights.\n\n'
          'The exact source tree includes vendored library sources and build scripts:\n'
          f'{source.replace("/commit/", "/tree/")}/media/libsoundtouch\n'
          f'{source.replace("/commit/", "/tree/")}/gfx/graphite2\n'
          f'{source.replace("/commit/", "/tree/")}/media/ffvpx\n\n'
          'The following notices are extracted from this build\'s about:license page.\n'
          'Its original HTML remains inside the engine in assets/omni.ja.\n\n')
runtime = root / 'app/src/main/assets/notices/runtime-dependencies.txt'
inventory = root / 'legal/runtime-inventory.json'
if runtime.exists():
    if not inventory.exists():
        raise SystemExit('Runtime notices need their inventory; run tools/audit-runtime-licenses.py first.')
    components = json.loads(inventory.read_text())['artifacts']
    engine = [a for a in components if a['group'] == 'org.mozilla.geckoview' and a['name'] == 'geckoview']
    digest = hashlib.sha256(artifacts[0].read_bytes()).hexdigest()
    if len(engine) != 1 or engine[0]['version'] != version or engine[0]['sha256'] != digest:
        raise SystemExit('Engine changed: regenerate the resolved runtime inventory before making release notices.')
    text += '\n\n' + runtime.read_text()
out = root / 'app/src/main/assets/notices/geckoview.txt'
out.write_text(header + text + '\n', encoding='utf-8')
print(f'Updated {out.name} from GeckoView {version}; source {source.rsplit("/", 1)[-1]}')
