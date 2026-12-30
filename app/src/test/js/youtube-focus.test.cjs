const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const { spawn } = require('node:child_process');
const dir = path.join(__dirname, '../../main/assets/guard');
const read = name => fs.readFileSync(path.join(dir, name), 'utf8');
const css = read('youtube-focus.css');
const script = read('youtube-focus.js');

test('YouTube focus honors the saved switch, stays scoped and follows same-document navigation', async () => {
  const entry = JSON.parse(read('manifest.json')).content_scripts.find(s => s.js.includes('youtube-focus.js'));
  assert.equal(entry.css_origin, 'user');
  assert.ok(entry.css.includes('youtube-focus.css') && entry.all_frames);
  for (const enabled of [false, true]) {
    const location = { pathname: '/' };
    let marker, changed;
    const document = { documentElement: { getAttribute: () => marker, setAttribute: (_, v) => marker = v } };
    require('node:vm').runInNewContext(script, { document, location, window: { addEventListener() {} },
      MutationObserver: class { constructor(cb) { changed = cb; } observe() {} },
      browser: { runtime: { sendNativeMessage(name) { assert.equal(name, 'youtubeFocus'); return Promise.resolve(enabled); } } }
    });
    await new Promise(resolve => setImmediate(resolve));
    assert.equal(marker, enabled ? 'home' : undefined);
    if (enabled) {
      location.pathname = '/watch'; changed(); assert.equal(marker, 'watch');
      location.pathname = '/results'; changed(); assert.equal(marker, 'other');
    }
  }
  for (const target of ['ytm-comments-entry-point-header-renderer', 'ytd-comments', 'ytm-reel-shelf-renderer',
    'a[href^="/shorts"]', 'ytm-video-with-context-renderer', 'ytd-rich-grid-renderer', '#related']) assert.ok(css.includes(target), target);
  assert.match(css, /display:\s*none\s*!important/);
  assert.doesNotMatch(css.replace(/\/\*[^]*?\*\//g, ""), /ytm-search|ytm-player|video\s*,|#player\b/);
});

// Use a disposable Chromium profile and the debugging pipe, never an existing browser.
// No npm dependencies. Inconclusive network probes warn unless CI requires a live result.
const pause = ms => new Promise(done => setTimeout(done, ms));
const SHORTS_QUERIES = ['cooking', 'recipe shorts', 'cat shorts', '#shorts'];
function launch(chrome, profile) {
  const child = spawn(chrome, ['--headless','--remote-debugging-pipe','--no-first-run','--disable-sync',
    '--disable-background-networking','--disable-gpu','--user-data-dir=' + profile,'about:blank'],
    { stdio: ['ignore','ignore','ignore','pipe','pipe'] });
  let id = 0, buffer = '';
  const waiting = new Map();
  child.stdio[4].setEncoding('utf8').on('data', chunk => {
    buffer += chunk;
    while (buffer.includes('\0')) {
      const index = buffer.indexOf('\0');
      const message = JSON.parse(buffer.slice(0, index));
      buffer = buffer.slice(index + 1);
      waiting.get(message.id)?.(message);
      waiting.delete(message.id);
    }
  });
  function send(method, params = {}, sessionId) {
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => reject(Error('No browser response to ' + method)), 7000);
      waiting.set(++id, m => { clearTimeout(timer); m.error ? reject(Error(m.error.message)) : resolve(m.result); });
      child.stdio[3].write(JSON.stringify({ method, id, params, sessionId }) + '\0');
    });
  }
  return { child, send };
}

test('rendered YouTube pages hide distractions and keep the player, mobile navigation and search results', async t => {
  function warn(reason) {
    const warning = 'YouTube live check inconclusive. ' + reason;
    if (process.env.REQUIRE_LIVE_YOUTUBE === '1') assert.fail(warning);
    console.warn('WARNING: ' + warning);
    t.skip(warning);
  }
  const offline = process.env.ALLOWLIST_OFFLINE === '1';
  const cache = path.join(os.homedir(), '.cache/ms-playwright');
  const chrome = [process.env.CHROME_BIN, '/usr/bin/chromium', '/usr/bin/google-chrome', '/usr/bin/chromium-browser',
    ...(fs.existsSync(cache) ? fs.readdirSync(cache).filter(d => d.startsWith('chromium-')).reverse()
      .map(d => path.join(cache, d, 'chrome-linux64/chrome')) : [])].find(f => f && fs.existsSync(f));
  if (!chrome) return warn('Set CHROME_BIN to a local Chromium executable.');
  const profile = fs.mkdtempSync(path.join(os.tmpdir(), 'allowlist-focus-'));
  const { child, send } = launch(chrome, profile);
  child.on('error', () => {});
  child.stdio[3].on('error', () => {});
  try {
    const { targetId } = await send('Target.createTarget', { url: 'about:blank' });
    const { sessionId } = await send('Target.attachToTarget', { targetId, flatten: true });
    const call = (method, params) => send(method, params, sessionId);
    async function evaluate(expression) {
      const result = await call('Runtime.evaluate', { expression, returnByValue: true });
      assert.ok(!result.exceptionDetails, 'Check script failed in Chromium');
      return result.result.value;
    }
    const style = 'const style=document.createElement("style");style.textContent=' + JSON.stringify(css) + ';document.head.append(style);';
    const visible = 'const visible=n=>n&&n.getClientRects().length>0&&getComputedStyle(n).visibility!=="hidden";';
    const fixture = await evaluate('(()=>{' + style + visible +
      'document.body.innerHTML="<video></video><ytm-video-with-context-renderer>related</ytm-video-with-context-renderer><div id=comments>comments</div><a href=/shorts/1>short</a>";' +
      'const count=()=>[...document.body.children].filter(visible).length;const counts=[count()];' +
      'for(const mode of ["watch","other"]){document.documentElement.dataset.allowlistYoutube=mode;counts.push(count())}return counts})()');
    assert.deepEqual(fixture, [4, 1, 2], 'YouTube focus CSS failed the visibility check');
    const navigation = await evaluate('(()=>{' + visible +
      'document.body.innerHTML="<ytm-pivot-bar-item-renderer><div class=pivot-w2w>Home</div></ytm-pivot-bar-item-renderer>' +
      '<ytm-pivot-bar-item-renderer><div role=tab class=pivot-shorts>Shorts</div></ytm-pivot-bar-item-renderer>' +
      '<ytm-pivot-bar-item-renderer><div class=pivot-you>You</div></ytm-pivot-bar-item-renderer>";' +
      'const shown=()=>[...document.body.children].filter(visible).map(n=>n.textContent);' +
      'delete document.documentElement.dataset.allowlistYoutube;const all=shown();' +
      'document.documentElement.dataset.allowlistYoutube="home";return [all,shown()]})()');
    assert.deepEqual(navigation, [['Home','Shorts','You'],['Home','You']], 'Mobile navigation must hide only Shorts when enabled');
    const desktop = await evaluate('(()=>{' + visible +
      'document.body.innerHTML="<video></video><ytd-comments>comments</ytd-comments><div id=related>suggestions</div><ytd-rich-grid-renderer>home</ytd-rich-grid-renderer><ytd-reel-shelf-renderer>shorts</ytd-reel-shelf-renderer><a href=/results>search</a>";' +
      'return ["home","watch","other"].map(mode=>{document.documentElement.dataset.allowlistYoutube=mode;' +
      'return [...document.body.children].filter(visible).map(el=>el.localName)})})()');
    assert.deepEqual(desktop, [['video','div','a'],['video','ytd-rich-grid-renderer','a'],
      ['video','div','ytd-rich-grid-renderer','a']], 'Desktop route or control visibility changed');
    if (offline) {
      if (process.env.REQUIRE_LIVE_YOUTUBE === '1') assert.fail('A live YouTube check was required for an offline build.');
      t.diagnostic('Offline build. Local rendering verified. Live pages skipped.');
      return;
    }
    await call('Network.setUserAgentOverride', { userAgent: 'Mozilla/5.0 (Android 15; Mobile; rv:145.0) Gecko/145.0 Firefox/145.0' });
    await call('Emulation.setDeviceMetricsOverride', { width: 412, height: 915, deviceScaleFactor: 1, mobile: true });
    await call('Page.navigate', { url: 'https://m.youtube.com/watch?v=M7lc1UVf-VE' });
    let ready = false;
    for (let i = 0; i < 18 && !ready; ++i) {
      await pause(500);
      ready = await evaluate('!!(document.querySelector("video") && document.querySelector("a[href^=\\\"/watch?\\\"]"))');
    }
    if (!ready) {
      const loaded = await evaluate('location.hostname==="m.youtube.com" && !!document.querySelector("video")');
      if (!loaded) return warn('YouTube unavailable, consent page, or unsupported browser.');
      assert.fail('YouTube video loaded but recommendations could not be identified. Check current markup.');
    }
    await pause(900);
    const results = await evaluate('(()=>{' + style + visible +
      'const groups=["video","a[href^=\\\"/watch?\\\"]","[id*=comment i], [aria-label*=comment i], ytm-comments-entry-point-header-renderer","a[href*=shorts]"];' +
      'const count=()=>groups.map(q=>[...document.querySelectorAll(q)].filter(visible).length);' +
      'const before=count();document.documentElement.dataset.allowlistYoutube="watch";return [before,count()]})()');
    t.diagnostic('Visible before/after [video, suggestions, comments, Shorts] ' + JSON.stringify(results));
    const [before, after] = results;
    if (after.slice(1).some(Boolean)) t.diagnostic(await evaluate('JSON.stringify([...document.querySelectorAll("a[href^=\\\"/watch?\\\"],[id*=comment i],[aria-label*=comment i]")].filter(n=>n.getClientRects().length).slice(0,8).map(n=>{let a=[];for(let i=0;i<5&&n;i++,n=n.parentElement)a.push(n.localName+"."+n.className+"#"+n.id);return a}))'));
    assert.ok(before[0] && after[0], 'Current video missing');
    assert.ok(before[1] && before[2], 'YouTube watch markup changed. Check recommendations and comments selectors.');
    assert.deepEqual(after.slice(1), [0,0,0], 'YouTube changed. Update youtube-focus.css before building.');
    // YouTube can paint the Shorts shelf before the ordinary results. Both must be visible before testing.
    let cards;
    for (const query of SHORTS_QUERIES) {
      await call('Page.navigate', { url: 'https://m.youtube.com/results?search_query=' + encodeURIComponent(query) });
      for (let i = 0; i < 16; i++) {
        await pause(500);
        cards = await evaluate('(()=>{' + visible + 'return location.pathname==="/results" && ' +
          '[...document.querySelectorAll("a[href^=\\\"/watch?\\\"]")].some(visible) && ' +
          '[...document.querySelectorAll("a[href^=\\\"/shorts/\\\"]")].some(visible)})()');
        if (cards) break;
      }
      if (cards) break;
    }
    if (!cards) return warn('No search returned both regular videos and Shorts to verify.');
    const search = await evaluate('(()=>{' + style + visible +
      'const count=()=>["a[href^=\\\"/watch?\\\"]","a[href^=\\\"/shorts/\\\"]","ytm-reel-shelf-renderer,ytm-shorts-lockup-view-model,ytm-shorts-lockup-view-model-v2"].map(q=>[...document.querySelectorAll(q)].filter(visible).length);' +
      'const before=count(); document.documentElement.dataset.allowlistYoutube="other";return [before,count()]})()');
    t.diagnostic('Search before/after [ordinary videos, Shorts links, Shorts cards] ' + JSON.stringify(search));
    assert.ok(search[0][0] && search[1][0], 'Regular YouTube results must remain visible');
    assert.deepEqual(search[1].slice(1), [0,0], 'Shorts are visible in YouTube search. Update youtube-focus.css.');
    // Mobile Home can still show a Shorts tab with no link, even when search passes.
    await call('Page.navigate', { url: 'https://m.youtube.com/' });
    let homeReady = false;
    for (let i = 0; i < 18 && !homeReady; i++) {
      await pause(500);
      homeReady = await evaluate('location.pathname === "/" && document.querySelectorAll("ytm-pivot-bar-item-renderer").length >= 2');
    }
    if (!homeReady) return warn('Mobile YouTube homepage navigation unavailable. Check its markup.');
    const home = await evaluate(`(()=>{ ${style} ${visible}
      const items = [...document.querySelectorAll('ytm-pivot-bar-item-renderer')].filter(visible);
      const shorts = items.filter(n => n.querySelector('.pivot-shorts, a[href^="/shorts"], [tab-identifier="FEshorts"]') ||
        n.textContent.trim().toLowerCase() === 'shorts');
      const count = () => [shorts.filter(visible).length, items.filter(n => !shorts.includes(n) && visible(n)).length];
      const before = count();
      document.documentElement.dataset.allowlistYoutube = 'home';
      return [before, count()];
    })()`);
    t.diagnostic('Homepage before/after [Shorts tab, other tabs] ' + JSON.stringify(home));
    assert.ok(home[0][0] && home[0][1], 'Could not identify Shorts and the other mobile home tabs. Check current markup.');
    assert.deepEqual(home[1], [0, home[0][1]], 'YouTube home must hide Shorts and keep the other tabs.');
  } catch (error) {
    if (error instanceof assert.AssertionError) throw error;
    warn(error.message);
  } finally {
    if (child.exitCode == null) child.kill();
    await pause(150);
    fs.rmSync(profile, { recursive: true, force: true, maxRetries: 3 });
  }
});

// ---- Further live checks: each opens its own throwaway Chromium, like the one above. -------------
// Shared setup: the mobile Firefox user agent and phone screen the app presents to YouTube.
async function youtubeSession(t, live = true) {
  function warn(reason) {
    const warning = 'YouTube live check inconclusive. ' + reason;
    if (process.env.REQUIRE_LIVE_YOUTUBE === '1') assert.fail(warning);
    console.warn('WARNING: ' + warning);
    t.skip(warning);
  }
  if (live && process.env.ALLOWLIST_OFFLINE === '1') { warn('Offline build: live pages skipped.'); return null; }
  const cache = path.join(os.homedir(), '.cache/ms-playwright');
  const chrome = [process.env.CHROME_BIN, '/usr/bin/chromium', '/usr/bin/google-chrome', '/usr/bin/chromium-browser',
    ...(fs.existsSync(cache) ? fs.readdirSync(cache).filter(d => d.startsWith('chromium-')).reverse()
      .map(d => path.join(cache, d, 'chrome-linux64/chrome')) : [])].find(f => f && fs.existsSync(f));
  if (!chrome) { warn('Set CHROME_BIN to a local Chromium executable.'); return null; }
  const profile = fs.mkdtempSync(path.join(os.tmpdir(), 'allowlist-focus-'));
  const { child, send } = launch(chrome, profile);
  child.on('error', () => {});
  child.stdio[3].on('error', () => {});
  async function close() {
    if (child.exitCode == null) child.kill();
    await pause(150);
    fs.rmSync(profile, { recursive: true, force: true, maxRetries: 3 });
  }
  try {
    const { targetId } = await send('Target.createTarget', { url: 'about:blank' });
    const { sessionId } = await send('Target.attachToTarget', { targetId, flatten: true });
    const call = (method, params) => send(method, params, sessionId);
    // YouTube enforces Trusted Types, so scripts run through DevTools rather than <script>.
    async function evaluate(expression, userGesture = false) {
      const result = await call('Runtime.evaluate', { expression, returnByValue: true, userGesture });
      assert.ok(!result.exceptionDetails, 'Check script failed in Chromium: ' +
        (result.exceptionDetails?.exception?.description || result.exceptionDetails?.text));
      return result.result.value;
    }
    async function until(expression, tries = 20) {
      for (let i = 0; i < tries; i++) { const v = await evaluate(expression); if (v) return v; await pause(500); }
      return null;
    }
    await call('Network.setUserAgentOverride', { userAgent: 'Mozilla/5.0 (Android 15; Mobile; rv:145.0) Gecko/145.0 Firefox/145.0' });
    await call('Emulation.setDeviceMetricsOverride', { width: 412, height: 915, deviceScaleFactor: 1, mobile: true });
    return { call, evaluate, until, warn, close };
  } catch (error) {
    await close();
    warn(error.message);
    return null;
  }
}

// Run on every build, including offline. Simulate the mobile player's stale measurements
// plus a new cue during PiP. No dependence on the timing of a live subtitle track.
test('YouTube keeps all four caption sizes through full screen, fill, PiP and back', async t => {
  const entry = JSON.parse(read('manifest.json')).content_scripts.find(s => s.js.includes('youtube-captions.js'));
  assert.ok(entry.all_frames && entry.css.includes('youtube-captions.css'));
  assert.equal(entry.css_origin, 'user');
  assert.deepEqual(entry.matches, ['https://*.youtube.com/*', 'https://*.youtube-nocookie.com/*']);
  const s = await youtubeSession(t, false);
  if (!s) return;
  try {
    function fixture() {
      document.head.innerHTML = '<meta name="viewport" content="width=device-width,initial-scale=1">';
      document.body.style.margin = 0;
      document.body.innerHTML = '<div id="player" style="position:relative;width:100%;height:232px">' +
        '<video></video><div class="ytp-caption-window-container" style="position:absolute;right:48px;top:0;height:100%;width:calc(100% - 48px)">' +
        '<div class="caption-window" style="position:absolute;bottom:2%;left:50%;margin-left:-40px;width:80px;text-align:center">' +
        '<span class="captions-text"><span class="caption-visual-line" style="display:block">' +
        '<span class="ytp-caption-segment" style="font:9px/11px sans-serif;white-space:nowrap">First line</span>' +
        '</span></span></div></div></div>';
      window.browser = { runtime: { connectNative(name) {
        if (name !== 'youtubeCaptions') throw Error(name);
        return { onMessage: { addListener(fn) { window.changeSize = fn; } } };
      } } };
      window.cue = () => document.querySelector('.ytp-caption-segment');
      window.metrics = () => {
        const el = cue(), style = getComputedStyle(el), box = el.getBoundingClientRect();
        const area = document.querySelector('#player').getBoundingClientRect();
        return { size: parseFloat(style.fontSize), visible: style.visibility === 'visible',
          lines: new Set(Array.from(el.getClientRects(), r => r.top)).size,
          centred: Math.abs(box.left + box.right - area.left - area.right) < 2,
          fits: box.left >= area.left && box.right <= area.right && box.top >= area.top && box.bottom <= area.bottom };
      };
    }
    await s.evaluate('(' + fixture + ')()');
    const style = read('youtube-captions.css') + '\n' + read('fill.css');
    await s.evaluate('const st=document.createElement("style");st.textContent=' + JSON.stringify(style) + ';document.head.append(st);');
    await s.evaluate(read('youtube-captions.js'));
    assert.equal((await s.evaluate('metrics()')).size, 18);
    await s.evaluate('cue().textContent="A line to read\\nfrom across\\nthe room in\\nlarge type."');
    async function check() {
      for (const size of [14, 18, 24, 34]) {
        const m = await s.evaluate('changeSize({size:' + size + '});metrics()');
        assert.deepEqual(m, { size, visible: true, lines: 4, centred: true, fits: true });
      }
    }
    await check();
    await s.evaluate('document.querySelector("#player").requestFullscreen();true', true);
    assert.ok(await s.until('!!document.fullscreenElement'));
    await check();
    await s.evaluate('document.querySelector("video").setAttribute("data-allowlist-fill","");cue().style.fontSize="12px"');
    await check();
    await s.evaluate('document.documentElement.setAttribute("data-allowlist-pip","");' +
      'cue().replaceWith(cue().cloneNode(true));cue().style.fontSize="6px"');
    assert.equal((await s.evaluate('metrics()')).visible, false);
    await s.evaluate('document.documentElement.removeAttribute("data-allowlist-pip")');
    assert.equal((await s.evaluate('metrics()')).size, 34, 'Expanding PiP should keep the last size without another message');
    await check();
    await s.evaluate('document.querySelector("video").removeAttribute("data-allowlist-fill");document.exitFullscreen();true');
    assert.ok(await s.until('!document.fullscreenElement'));
    await check();
    const wrapped = await s.evaluate('cue().textContent="These words should wrap onto several lines at the selected size.";metrics()');
    assert.ok(wrapped.lines >= 2 && wrapped.fits && wrapped.size === 34, JSON.stringify(wrapped));
  } finally {
    await s.close();
  }
});

// Exercise the packaged script, including the signal to Gecko, without requiring autoplay.
test('Shorts hide idle controls, preserve captions and gestures and restore both bars', async t => {
  const entry = JSON.parse(read('manifest.json')).content_scripts.find(s => s.js.includes('shorts-controls.js'));
  assert.ok(!entry.all_frames && entry.css.includes('shorts-controls.css'));
  assert.equal(entry.css_origin, 'user');
  assert.deepEqual(entry.matches, ['https://m.youtube.com/*', 'https://www.youtube.com/*']);
  const s = await youtubeSession(t, false);
  if (!s) return;
  try {
    function fixture() {
      document.body.innerHTML = '<ytm-app><yt-top-bar-view-model>Back</yt-top-bar-view-model></ytm-app>' +
        '<shorts-video><video></video><span class="ytp-caption-segment">Captions</span>' +
        '<div id="gesture-layer">Swipe</div><ytm-reel-player-overlay-renderer>' +
        '<yt-reel-channel-bar-view-model>Creator</yt-reel-channel-bar-view-model>' +
        '<yt-shorts-video-title-view-model>Title</yt-shorts-video-title-view-model>' +
        '<reel-action-bar-view-model>Actions</reel-action-bar-view-model></ytm-reel-player-overlay-renderer>' +
        '<yt-mweb-shorts-player-controls>Progress</yt-mweb-shorts-player-controls></shorts-video>';
      window.route = { pathname: '/shorts/Z2Hq7uhp67Y' };
      window.calls = [];
      window.browser = {runtime: {sendNativeMessage: async (name, value) => calls.push([name, value.hidden])}};
      const video = document.querySelector('video');
      let stopped = false;
      Object.defineProperty(video, 'paused', { get: () => stopped });
      window.playing = on => {
        stopped = !on;
        video.dispatchEvent(new Event(on ? 'playing' : 'pause'));
      };
      window.visible = () => ['yt-top-bar-view-model', 'reel-action-bar-view-model', 'yt-mweb-shorts-player-controls',
        'yt-reel-channel-bar-view-model', 'yt-shorts-video-title-view-model',
        'video', '#gesture-layer', '.ytp-caption-segment'].map(q => !!document.querySelector(q).getClientRects().length);
      let callback;
      window.startTimer = (fn, delay) => { callback = fn; return delay; };
      window.stopTimer = () => { callback = null; };
      window.idle = () => { if (callback) { const run = callback; callback = null; run(); } };
    }
    await s.evaluate('(' + fixture + ')()');
    await s.evaluate('const st=document.createElement("style");st.textContent=' +
      JSON.stringify(read('shorts-controls.css')) + ';document.head.append(st)');
    await s.evaluate('((location, setTimeout, clearTimeout) => {\n' + read('shorts-controls.js') +
      '\n})(route, startTimer, stopTimer)');
    const shown = Array(8).fill(true);
    const quiet = [false, false, false, true, true, true, true, true];
    assert.deepEqual(await s.evaluate('playing(true); visible()'), shown);
    assert.deepEqual(await s.evaluate('idle(); visible()'), quiet);
    for (const type of ['mousePressed', 'mouseReleased'])
      await s.call('Input.dispatchMouseEvent', { type, x: 20, y: 20, button: 'left', clickCount: 1 });
    assert.deepEqual(await s.evaluate('visible()'), shown);
    assert.deepEqual(await s.evaluate('calls'), [['shortsControls', true], ['shortsControls', false]]);
    assert.deepEqual(await s.evaluate('idle(); visible()'), quiet);
    assert.deepEqual(await s.evaluate('playing(false); idle(); visible()'), shown);
    assert.deepEqual(await s.evaluate('playing(true); window.dispatchEvent(new Event("pointerdown")); idle(); visible()'), shown);
    assert.deepEqual(await s.evaluate('window.dispatchEvent(new Event("pointerup")); idle(); visible()'), quiet);
    await s.evaluate('route.pathname="/@creator/shorts"; document.body.append("Creator")');
    assert.deepEqual(await s.evaluate('visible()'), shown);
    assert.deepEqual(await s.evaluate('playing(true); idle(); visible()'), shown);
    assert.deepEqual(await s.evaluate('route.pathname="/shorts/abcdefghijk"; playing(true); idle(); visible()'), quiet);
    assert.deepEqual(await s.evaluate('window.dispatchEvent(new Event("pagehide")); visible()'), shown);
  } finally { await s.close(); }
});

// Shorts are closed by the address rule (Policy: youtube.com/shorts/…, checked on every address
// change, including YouTube's in-page ones). That only works while YouTube opens a Short at that
// address, so open a real one from search the way a tap does and check where it lands.
test('a Short opened from YouTube lands on a /shorts/ address, which the Shorts rule closes', async t => {
  const s = await youtubeSession(t);
  if (!s) return;
  try {
    let link = null;
    for (const query of SHORTS_QUERIES) {
      await s.call('Page.navigate', { url: 'https://m.youtube.com/results?search_query=' + encodeURIComponent(query) });
      link = await s.until('(()=>{const a=[...document.querySelectorAll("a[href^=\\"/shorts/\\"]")].find(a=>a.getClientRects().length);' +
        'return a ? a.getAttribute("href") : null})()', 16);
      if (link) break;
    }
    if (!link) return s.warn('YouTube search showed no Shorts to open.');
    await s.evaluate('[...document.querySelectorAll("a[href^=\\"/shorts/\\"]")].find(a=>a.getClientRects().length).click()', true);
    const landed = await s.until('location.pathname !== "/results" && location.pathname', 16);
    t.diagnostic('Opened ' + link + ', landed on ' + landed);
    assert.ok(landed, 'Tapping a Short left the search page unchanged. Check how YouTube opens Shorts.');
    // The same test as Allowlist.Address.isYouTubeShort: the first path segment is "shorts".
    assert.equal(landed.replace(/^\/+/, '').split('/')[0], 'shorts',
      'YouTube opened a Short at ' + landed + ', which the Shorts rule (Policy.kt, isYouTubeShort) does not close.');
    const ready = await s.until('document.querySelector("shorts-video video")?.getClientRects().length', 16);
    if (!ready) return s.warn('No mobile Shorts player was available to check.');
    // A laid-out title can still be transparent, clipped, or in the next Short below this one.
    // Check the text inside the visible slide after the controls have settled.
    function visibleParts() {
      return ['ytm-app #header-bar, ytm-mobile-topbar-renderer, ytm-app yt-top-bar-view-model', 'shorts-video reel-action-bar-view-model, shorts-video .reel-player-overlay-actions',
        'shorts-video video', 'shorts-video #gesture-layer',
        'shorts-video yt-reel-channel-bar-view-model', 'shorts-video yt-shorts-video-title-view-model'].map(q =>
        [...document.querySelectorAll(q)].some(el => {
          if (!el.getClientRects().length) return false;
          if (!q.includes('channel-bar') && !q.includes('video-title')) return true;
          const text = el.querySelector('h1') || el;
          const r = text.getBoundingClientRect();
          return text.textContent.trim() && text.checkVisibility({opacityProperty: true, visibilityProperty: true}) &&
            r.width > 0 && r.height > 0 && r.left < innerWidth && r.right > 0 &&
            r.top >= 0 && r.bottom <= Math.min(innerHeight, document.documentElement.clientHeight) + 1;
        }));
    }
    const parts = '(' + visibleParts + ')()';
    const before = await s.until('(()=>{const v=' + parts + ';return v.every(Boolean) && v})()', 10);
    assert.ok(before, 'Mobile Shorts markup changed. Check the controls, gesture layer, creator and title.');
    await s.evaluate('const quietStyle=document.createElement("style");quietStyle.textContent=' +
      JSON.stringify(read('shorts-controls.css')) + ';document.head.append(quietStyle);' +
      'document.documentElement.setAttribute("data-allowlist-quiet-short","")');
    await s.evaluate('const shortVideo=document.querySelector("shorts-video video");' +
      'shortVideo.muted=true; shortVideo.play().catch(()=>{}); true', true);
    await pause(4000);
    t.diagnostic('Short at ' + await s.evaluate('shortVideo.currentTime') + ' s. Layout check also runs with autoplay blocked.');
    assert.deepEqual(await s.evaluate(parts), [false, false, true, true, true, true],
      'Idle hides buttons while keeping the video, gestures, creator and title visible.');
    assert.deepEqual(await s.evaluate('document.documentElement.removeAttribute("data-allowlist-quiet-short");' + parts), before);
  } catch (error) {
    if (error instanceof assert.AssertionError) throw error;
    s.warn(error.message);
  } finally {
    await s.close();
  }
});

// Full-screen captions (youtube-player.js with fill.css): with a wide video and the phone
// upright, captions move to just below the picture. Use the real player, in real full screen,
// with the app's own script and styles. Ask for the player's sample if the track is unavailable.
test('full-screen captions sit just below the picture on the real YouTube player', async t => {
  const s = await youtubeSession(t);
  if (!s) return;
  try {
    await s.call('Page.navigate', { url: 'https://m.youtube.com/watch?v=M7lc1UVf-VE' });
    if (!await s.until('!!document.querySelector("#movie_player video")')) return s.warn('YouTube player unavailable.');
    await pause(1000);
    let playing = false;
    for (let i = 0; i < 20 && !playing; i++) {
      playing = await s.evaluate('(()=>{const v=document.querySelector("#movie_player video");return !v.paused&&v.currentTime>0.3&&v.videoWidth>0})()');
      if (!playing) {
        await s.evaluate('(()=>{const p=document.querySelector("#movie_player");p.mute&&p.mute();p.playVideo&&p.playVideo()})()', true);
        await pause(700);
      }
    }
    if (!playing) return s.warn('The YouTube video did not start.');
    await s.evaluate('(()=>{const p=document.querySelector("#movie_player");p.loadModule&&p.loadModule("captions");' +
      'p.setOption&&p.setOption("captions","track",{languageCode:"en"})})()');
    const container = await s.until('!!document.querySelector("#movie_player .ytp-caption-window-container")', 12);
    assert.ok(container, 'YouTube\'s player has no .ytp-caption-window-container. Update youtube-player.js.');
    const full = await s.evaluate('document.querySelector("#movie_player").requestFullscreen().then(()=>!!document.fullscreenElement,()=>false)', true);
    if (!full) return s.warn('Chromium refused full screen.');
    await pause(800);
    await s.evaluate(read('youtube-player.js') + ';window.__allowlistPlayer=youtubePlayer();true');
    await s.evaluate('(()=>{const st=document.createElement("style");st.textContent=' +
      JSON.stringify(read('fill.css') + '\n' + read('youtube-captions.css')) +
      ';document.head.append(st);return true})()');
    await s.evaluate('document.querySelector("#movie_player").setOption?.("captions","sampleSubtitles",true);true');
    await pause(300);
    const real = await s.evaluate('(()=>{const root=document.fullscreenElement,c=root.querySelector(".ytp-caption-window-container");' +
      'let w=c.querySelector(".caption-window");const real=!!w;if(!w){w=document.createElement("div");' +
      'w.className="caption-window ytp-caption-window-bottom";' +
      'w.style.cssText="text-align:center;left:50%;width:300px;margin-left:-150px;bottom:2%;position:absolute";' +
      'const mk=(c,p)=>{const e=document.createElement("span");e.className=c;p.append(e);return e};' +
      'mk("ytp-caption-segment",mk("caption-visual-line",mk("captions-text",w))).textContent="Caption line";c.append(w)}' +
      'window.__allowlistPlayer.update(document.querySelector("#movie_player video"),"top",-15,30);return real})()');
    await pause(700);
    const r = await s.evaluate('(()=>{const root=document.fullscreenElement,w=root.querySelector(".ytp-caption-window-container .caption-window"),' +
      'box=root.getBoundingClientRect(),v=document.querySelector("#movie_player video"),seg=w?.querySelector(".ytp-caption-segment");' +
      'return {size:seg&&getComputedStyle(seg).fontSize,top:w?.getBoundingClientRect().top,' +
      'expected:box.width*v.videoHeight/v.videoWidth+4,root:[box.width,box.height],video:[v.videoWidth,v.videoHeight]}})()');
    t.diagnostic((real ? 'Real' : 'Stand-in') + ' caption: ' + JSON.stringify(r));
    assert.equal(r.size, '18px', 'The default YouTube caption size did not apply. Check youtube-captions.css.');
    assert.ok(r.root[1] > r.root[0] && r.video[0] > r.video[1], 'Not an upright screen with a wide video: ' + JSON.stringify(r));
    assert.ok(Math.abs(r.top - r.expected) <= 3,
      'Full-screen captions are at ' + Math.round(r.top) + 'px, not just below the picture (' + Math.round(r.expected) +
      'px). Check youtube-player.js and fill.css against YouTube\'s current player.');
  } catch (error) {
    if (error instanceof assert.AssertionError) throw error;
    s.warn(error.message);
  } finally {
    await s.close();
  }
});
