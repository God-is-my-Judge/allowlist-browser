// Built into the Allowlist Browser. A page shown inside another page, such as a YouTube video in an
// article, spends its own site's daily minutes, and closes when that site's time is up. This script
// runs only in such inner pages, and stays connected only while the app has a schedule or a limit.
// It tells the app when something here plays, and when someone is using it (a tap, a scroll or a
// key; for a minute afterwards). It sends the inner page's own address and nothing it contains.
'use strict';

(() => {
  if (window === window.top) return;
  const LINGER = 60000;        // ms: still in use this long after the last touch
  const CHECK = 5000;          // ms between looks for a player that was taken out while playing
  const media = new Set();
  let port = null;
  let touched = false;
  let used = false;
  let last = 0;
  let timer = null;
  let told = '';

  function tell() {
    if (!port) return;
    for (const m of media) if (m.paused || m.ended || m.error || !m.isConnected) media.delete(m);
    used = touched && Date.now() - last < LINGER;
    clearTimeout(timer);
    timer = media.size || used ? setTimeout(tell, media.size ? CHECK : LINGER - (Date.now() - last)) : null;
    const state = { playing: media.size > 0, used, touched, url: location.href };
    const text = JSON.stringify(state);
    if (text === told) return;
    told = text;
    try { port.postMessage(state); } catch (e) { drop(); }
  }

  function drop() {
    clearTimeout(timer);
    timer = null;
    port = null;
    told = '';
  }

  function connect() {
    if (port) return;
    let connection;
    try { connection = browser.runtime.connectNative('embed'); } catch (e) { return; }
    port = connection;
    connection.onDisconnect.addListener(() => { if (port === connection) drop(); });
    connection.onMessage.addListener(m => {
      if (port !== connection || !m || m.close !== true) return;
      for (const el of document.querySelectorAll('video, audio')) try { el.pause(); } catch (e) { /* going anyway */ }
      // Ends the page and everything it was playing or fetching. Loading it again is refused.
      location.replace('about:blank');
    });
    for (const el of document.querySelectorAll('video, audio')) if (!el.paused) media.add(el);
    tell();
  }

  function playing(e) {
    if (typeof e.target.paused !== 'boolean') return;
    media.add(e.target);
    tell();
  }
  function touch(e) {
    if (!e.isTrusted) return;
    touched = true;
    last = Date.now();
    if (!used) tell();
  }
  for (const type of ['play', 'playing']) document.addEventListener(type, playing, true);
  for (const type of ['pause', 'ended', 'emptied', 'error']) document.addEventListener(type, tell, true);
  for (const type of ['pointerdown', 'touchmove', 'wheel', 'keydown'])
    window.addEventListener(type, touch, { capture: true, passive: true });
  // Back can bring the outer page out of memory with this one still in it, without a new request.
  window.addEventListener('pageshow', e => { if (e.persisted) connect(); });
  window.addEventListener('pagehide', () => { const old = port; drop(); if (old) old.disconnect(); });
  connect();
})();
