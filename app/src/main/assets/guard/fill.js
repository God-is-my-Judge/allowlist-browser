// Built into the Allowlist Browser. Zoom to fill: while this document is full screen, the app can
// make its video cover the whole screen, trimming the edges instead of showing black bars (a pinch
// in full screen switches it). And when a full-screen video shrinks to the picture-in-picture
// window, the window shows only the video, whole: whatever the player had over it, such as
// YouTube's list of videos up next, is hidden until the window opens again. If the player leaves
// full screen meanwhile (some do as the screen turns), the window keeps showing only the video.
// This script connects only while the document is full screen, or its video is in the small
// window, and marks only the one video being shown (the one playing, or else the largest), looking
// inside players built from web components too, and the elements it sits in, so that none of them
// holds it in a smaller box; fill.css does the rest. It tells the app that video's picture size, so the small window can take
// its shape. On an upright screen, a video that isn't zoomed is placed by the browser, not the player:
// centred, or a wide one at the top (Settings › Browser › Video). YouTube, entering full screen with
// the phone kept upright, left it where its smaller player had been, at the top. The only other
// measurement sent is the share of black bars in the picture (see measure()). On YouTube we also
// fit its controls and captions to this layout locally (youtube-player.js).
'use strict';

(() => {
  const MARK = 'data-allowlist-fill';
  const KEEP = 'data-allowlist-pip';
  const PATH = 'data-allowlist-fill-path';
  const PLACE = 'data-allowlist-place';
  const PLACE_PATH = 'data-allowlist-place-path';
  let port = null;
  let fill = false;
  let pip = false;
  let top = false;
  let back = -15;
  let forward = 0;
  const youtube = typeof location !== 'undefined' && /(^|\.)youtube(?:-nocookie)?\.com$/i.test(location.hostname)
    ? youtubePlayer() : null;
  let marked = null;
  let placed = null;
  let placedAt = '';
  let placePath = [];
  let kept = [];
  let path = [];
  let told = '';

  // Black bars built into the picture: a film's letterbox inside a 16:9 frame, as trailers often
  // have. The small window trims them and takes the shape of the film itself. Measured on a small
  // copy of the frame every so often: the share of the height that's black at the top and at the
  // bottom alike. A dark scene can look like bars, so a share counts once two copies agree, and
  // afterwards only shrinks: a lighter frame shows the bars were smaller. Each new picture (the
  // next video, an ad) is measured afresh. Only the share leaves the page, nothing of the picture.
  const SAMPLE_EVERY = 1500;   // ms
  const ROWS = 120;            // rows measured, whatever the picture's height
  const COLUMNS = 32;
  const DARK = 28;             // the brightest a bar's pixel can be, of 255
  const SMALLEST = 0.03;       // less than this is no bars
  const MOST = 0.3;            // more than this is a dark scene, not bars
  let bars = 0;
  let seen = null;             // the smallest share measured for this picture
  let samples = 0;
  let picture = '';
  let sampler = null;
  let canvas = null;
  let unreadable = false;

  function shadow(el) { return el.openOrClosedShadowRoot || el.shadowRoot || null; }

  function collect(node, out) {
    const own = shadow(node);
    if (own) collect(own, out);
    for (const video of node.querySelectorAll('video')) out.push(video);
    for (const el of node.querySelectorAll('*')) { const inner = shadow(el); if (inner) collect(inner, out); }
    return out;
  }

  function shown() {
    const full = document.fullscreenElement;
    // Out of full screen while in the small window: the video already kept stays.
    if (!full) return pip && kept.length ? kept[0] : null;
    let best = null;
    let bestScore = 0;
    for (const video of full.localName === 'video' ? [full] : collect(full, [])) {
      const box = video.getBoundingClientRect();
      const area = box.width * box.height;
      if (!(area > 0)) continue;
      const score = area + (video.paused ? 0 : 1e9); // a playing video first
      if (score > bestScore) { best = video; bestScore = score; }
    }
    return best;
  }

  // The video and every element it sits in, out to the root, through web components' hosts.
  function line(video) {
    const out = [];
    for (let el = video; el; el = el.parentElement || (el.parentNode && el.parentNode.host) || null) out.push(el);
    return out;
  }

  // The shown video's picture size and its bars, once known and whenever they change (the next video may have another shape).
  function tell(video) {
    if (!port || !video || !(video.videoWidth > 0) || !(video.videoHeight > 0)) return;
    const size = video.videoWidth + 'x' + video.videoHeight + '/' + bars;
    if (size === told) return;
    told = size;
    try { port.postMessage({ size: [video.videoWidth, video.videoHeight], bars }); } catch (e) { /* the app went away */ }
  }

  // The share of [video]'s height that's black at the top and at the bottom alike, in this frame;
  // null when this frame can't say (not yet shown, all black, upright, or not readable here).
  function measure(video) {
    if (unreadable || !(video.videoWidth > video.videoHeight) || !(video.readyState >= 2)) return null;
    try {
      canvas = canvas || document.createElement('canvas');
      canvas.width = COLUMNS;
      canvas.height = ROWS;
      const context = canvas.getContext('2d', { willReadFrequently: true });
      context.drawImage(video, 0, 0, COLUMNS, ROWS);
      const data = context.getImageData(0, 0, COLUMNS, ROWS).data;
      const dark = y => {
        for (let x = 2; x < COLUMNS - 2; x++) {
          const i = (y * COLUMNS + x) * 4;
          if (data[i] > DARK || data[i + 1] > DARK || data[i + 2] > DARK) return false;
        }
        return true;
      };
      let top = 0;
      while (top < ROWS && dark(top)) top++;
      if (top === ROWS) return null; // a black frame says nothing
      let bottom = 0;
      while (dark(ROWS - 1 - bottom)) bottom++;
      return Math.min(top, bottom) / ROWS;
    } catch (e) {
      unreadable = true; // the picture can't be read here: the window keeps its whole shape
      return null;
    }
  }

  function sample() {
    const video = port ? shown() : null;
    if (!video) return;
    const now = video.currentSrc + ' ' + video.videoWidth + 'x' + video.videoHeight;
    if (now !== picture) { picture = now; seen = null; samples = 0; bars = 0; tell(video); }
    const share = measure(video);
    if (share === null) return;
    seen = seen === null ? share : Math.min(seen, share);
    if (++samples < 2) return;
    // Half a row more: a sliver of film trimmed shows less than a sliver of black left.
    const trimmed = seen < SMALLEST || seen > MOST ? 0 : Math.round((seen + 0.5 / ROWS) * 1000) / 1000;
    if (trimmed !== bars) { bars = trimmed; tell(video); }
  }

  function startSampling() {
    if (sampler === null && typeof setInterval === 'function') sampler = setInterval(sample, SAMPLE_EVERY);
  }

  function stopSampling() {
    if (sampler !== null && typeof clearInterval === 'function') clearInterval(sampler);
    sampler = null;
    bars = 0; seen = null; samples = 0; picture = '';
  }

  function apply() {
    const video = port ? shown() : null;
    tell(video);
    const want = fill ? video : null;
    if (want !== marked) {
      if (marked) marked.removeAttribute(MARK);
      marked = want;
      if (marked) marked.setAttribute(MARK, '');
    }
    path = remark(PATH, path, want ? line(want).slice(1) : []);
    kept = remark(KEEP, kept, pip && video ? line(video) : []);
    // Neither zoomed nor in the small window: the browser places it (fill.css, upright screens only).
    const place = !fill && !pip && document.fullscreenElement ? video : null;
    const at = place ? (top && place.videoWidth > place.videoHeight ? 'top' : 'centre') : '';
    if (place !== placed || at !== placedAt) {
      if (placed) placed.removeAttribute(PLACE);
      placed = place;
      placedAt = at;
      if (placed) placed.setAttribute(PLACE, at);
    }
    placePath = remark(PLACE_PATH, placePath, place ? line(place).slice(1) : []);
    youtube?.update(pip ? null : video, at, back, forward);
  }

  // Moves a mark from one set of elements to another, unless it's the same set.
  function remark(attr, old, now) {
    if (now.length === old.length && now.every((el, i) => el === old[i])) return old;
    for (const el of old) el.removeAttribute(attr);
    for (const el of now) el.setAttribute(attr, '');
    return now;
  }

  // Back from the small window: the player measures itself again, as if the screen had changed.
  // It may have sized itself while the window was changing and kept a box smaller than the screen.
  function remeasure() {
    const resize = () => { try { window.dispatchEvent(new Event('resize')); } catch (e) { /* gone */ } };
    if (typeof requestAnimationFrame === 'function') requestAnimationFrame(resize);
    if (typeof setTimeout === 'function') setTimeout(resize, 500);
  }

  function disconnect() {
    const old = port;
    port = null;
    stopSampling();
    fill = false;
    pip = false;
    top = false;
    told = '';
    apply();
    if (old) old.disconnect();
  }

  function update() {
    if (!document.fullscreenElement) {
      if (port && pip) { apply(); return; } // the small window still shows the video
      disconnect();
      return;
    }
    if (port) { apply(); return; }
    let connection;
    try { connection = browser.runtime.connectNative('fill'); } catch (e) { return; }
    port = connection;
    connection.onMessage.addListener(m => {
      if (port !== connection || !m || typeof m.fill !== 'boolean') return;
      const wasPip = pip;
      fill = m.fill;
      pip = m.pip === true;
      top = m.top === true;
      back = m.back === 0 || m.back === -30 ? m.back : -15;
      forward = m.forward === 15 || m.forward === 30 ? m.forward : 0;
      if (!document.fullscreenElement && !pip) { disconnect(); return; } // the window closed after full screen ended
      apply();
      if (wasPip && !pip) remeasure();
    });
    startSampling();
    connection.onDisconnect.addListener(() => {
      if (port !== connection) return;
      port = null;
      stopSampling();
      fill = false;
      pip = false;
      top = false;
      told = '';
      apply();
    });
    apply();
  }

  document.addEventListener('fullscreenchange', update, true);
  document.addEventListener('play', () => { if (port) apply(); }, true);
  // A video's picture size changed, or became known: wide or not decides where it's placed.
  document.addEventListener('resize', e => { if (port && e.target === shown()) apply(); }, true);
  document.addEventListener('loadedmetadata', e => { if (port && e.target === shown()) apply(); }, true);

  update();
})();
