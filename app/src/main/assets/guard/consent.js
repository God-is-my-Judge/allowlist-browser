// Cookie notices (Settings › Browser › Privacy › Hide cookie notices, on unless switched off). The app
// sends each page only whether it's on; nothing about the page is sent back.
//
// A notice is hidden without an answer, as Brave does: the well-known consent services' boxes by
// consent.css at once, any other by what it is (it floats over the page, speaks of cookies or
// consent, and offers buttons), with whatever dims the page behind it and its scroll lock. A notice
// that covers the page until a choice is made (a modal, which can hold back what the page does, such
// as Bandcamp's Play) also gets the refusal it offers pressed, once hidden: Reject all, Necessary only
// and the like. Accept is never pressed. Hidden first, it doesn't fade out: a fade the site runs by
// itself can leave its last frame on screen until the next touch.
(() => {
  'use strict';
  if (globalThis.allowlistConsentInitialized) return;
  globalThis.allowlistConsentInitialized = true;

  const OFF = 'data-allowlist-consent-off';
  const HIDDEN = 'data-allowlist-consent-hidden';
  const UNLOCK = 'data-allowlist-consent-unlock';
  const SCAN_FOR = 30000;          // ms after the page starts: notices come late, but not forever
  const MAX_TEXT = 2500;           // longer than a notice: an article, a page
  const BUTTONS = 'button, [role="button"], a[href], input[type="button"], input[type="submit"]';

  const NOTICE = /\bcookies?\b|\bconsent\b|\bgdpr\b|tracking technolog|privacy (?:choices|preferences|settings)/i;
  const CHOICE = /\b(?:accept|agree|allow|reject|decline|deny|refuse|disagree|necessary|essential|manage|preferences|settings|customi[sz]e|options|got it|ok(?:ay)?|continue|understand|dismiss|close)\b/i;
  const REFUSE = /\b(?:reject|decline|deny|refuse|disagree)\b|\b(?:only|strictly)\s+(?:necessary|essential|required)\b|\b(?:necessary|essential|required)(?:\s+cookies)?\s+only\b|continue without (?:accepting|agreeing|consent)|\bdo(?: not|n[’']t) (?:accept|agree|consent)\b|\bno,? thanks\b/i;
  const ACCEPT_ALL = /\b(?:accept|allow|agree(?: to)?)\s+all\b/i;

  /** Words on a button that refuse what isn't needed, and never accept it all. */
  function refuses(label) {
    const t = String(label || '').replace(/\s+/g, ' ').trim();
    return t.length > 0 && t.length <= 60 && REFUSE.test(t) && !ACCEPT_ALL.test(t);
  }

  /** Text that reads as a cookie or consent notice, short enough to be one. */
  function readsAsNotice(text) {
    return text.length >= 20 && text.length <= MAX_TEXT && NOTICE.test(text);
  }

  const api = { refuses, readsAsNotice, CHOICE };
  if (typeof globalThis.allowlistConsentExport === 'function') { globalThis.allowlistConsentExport(api); return; }

  const root = document.documentElement;
  let on = true;
  let port = null;
  let observer = null;
  let queued = null;
  let suspended = false;
  const started = Date.now();
  const handled = new WeakSet();

  const textOf = el => (el.innerText || el.textContent || '').replace(/\s+/g, ' ').trim();
  const labelOf = b => String(b.value || textOf(b) || b.getAttribute('aria-label') || '').slice(0, 80);
  const viewport = () => ({ w: innerWidth || 1, h: innerHeight || 1 });

  function shown(el) {
    const r = el.getBoundingClientRect();
    if (r.width < 1 || r.height < 1) return false;
    const s = getComputedStyle(el);
    return s.visibility !== 'hidden' && s.display !== 'none' && +s.opacity !== 0;
  }

  function floats(el) {
    const p = getComputedStyle(el).position;
    return p === 'fixed' || p === 'sticky' || el.matches('dialog[open], [role="dialog"], [role="alertdialog"], [aria-modal="true"]');
  }

  function choices(el) {
    return [...el.querySelectorAll(BUTTONS)].filter(b => shown(b) && CHOICE.test(labelOf(b)));
  }

  // Something fixed that fills most of the screen with no words: what dims the page behind a modal.
  function backdrop(el) {
    if (handled.has(el) || el.hasAttribute(HIDDEN) || getComputedStyle(el).position !== 'fixed') return false;
    const r = el.getBoundingClientRect(), v = viewport();
    return r.width * r.height >= 0.8 * v.w * v.h && textOf(el).length < 3 &&
      !el.querySelector('img, picture, video, canvas, iframe, svg, main, article');
  }

  function backdrops(notice) {
    const near = new Set([...document.body.children]);
    for (let p = notice.parentElement; p && p !== document.body; p = p.parentElement) {
      for (const c of p.children) near.add(c);
    }
    return [...near].filter(el => el !== notice && !el.contains(notice) && backdrop(el));
  }

  function modal(notice, dims) {
    if (notice.matches('dialog[open], [aria-modal="true"]') || notice.querySelector('[aria-modal="true"]')) return true;
    if (dims.length) return true;
    const r = notice.getBoundingClientRect(), v = viewport();
    return r.width * r.height >= 0.4 * v.w * v.h;
  }

  // From a word such as "cookies", up to the outermost element that floats over the page and is
  // still notice-sized. Never the page itself, a video, or the page's main text.
  function noticeAround(start) {
    let found = null;
    for (let el = start; el && el !== document.body && el !== root; el = el.parentElement) {
      const text = textOf(el);
      if (text.length > MAX_TEXT) break;
      if (el.querySelector('video, main, article')) break;
      if (floats(el)) found = el;
    }
    if (!found || handled.has(found) || found.hasAttribute(HIDDEN) || !shown(found)) return null;
    return readsAsNotice(textOf(found)) && choices(found).length ? found : null;
  }

  function hide(notice, dims) {
    notice.setAttribute(HIDDEN, '');
    for (const d of dims) d.setAttribute(HIDDEN, '');
    // The scroll lock that came with it.
    for (const el of [root, document.body]) {
      if (getComputedStyle(el).overflowY === 'hidden') el.setAttribute(UNLOCK, '');
    }
  }

  function handle(notice) {
    handled.add(notice);
    const dims = backdrops(notice);
    const refusal = modal(notice, dims) ?
      [...notice.querySelectorAll(BUTTONS)].find(b => shown(b) && refuses(labelOf(b))) : null;
    hide(notice, dims);
    refusal?.click();
  }

  function scan(from = document.body) {
    queued = null;
    if (!on || !document.body || Date.now() - started > SCAN_FOR) return stop();
    const walker = document.createTreeWalker(from, NodeFilter.SHOW_TEXT, {
      acceptNode: n => NOTICE.test(n.data) ? NodeFilter.FILTER_ACCEPT : NodeFilter.FILTER_SKIP,
    });
    const seen = new Set();
    for (let n = walker.nextNode(), i = 0; n && i < 200; n = walker.nextNode(), i++) {
      const el = n.parentElement;
      if (!el || seen.has(el)) continue;
      seen.add(el);
      const notice = noticeAround(el);
      if (notice) handle(notice);
    }
  }

  function queue() {
    if (queued === null && on && !suspended) queued = setTimeout(scan, 400);
  }

  // A notice added to the page is checked at once, before it's drawn: hidden mid-way through the
  // fade it comes in with, it can leave that half-faded frame on screen until the next touch.
  function added(records) {
    if (!on || suspended) return;
    for (const r of records) {
      for (const n of r.addedNodes) {
        if (n.nodeType === 1 && NOTICE.test((n.textContent || '').slice(0, MAX_TEXT))) scan(n);
      }
    }
    queue();
  }

  function start() {
    if (!on || observer || !document.body || Date.now() - started > SCAN_FOR) return;
    observer = new MutationObserver(added);
    observer.observe(document.body, { childList: true, subtree: true });
    queue();
    setTimeout(stop, Math.max(0, SCAN_FOR - (Date.now() - started)) + 500);
  }

  function stop() {
    observer?.disconnect();
    observer = null;
    if (queued !== null) clearTimeout(queued);
    queued = null;
  }

  function configure(value) {
    on = value;
    if (on) { root.removeAttribute(OFF); start(); }
    else { root.setAttribute(OFF, ''); stop(); }
  }

  let retryTimer = null;
  let retryDelay = 100;

  function retry() {
    if (retryTimer !== null || suspended) return;
    retryTimer = setTimeout(() => { retryTimer = null; connect(); }, retryDelay);
    retryDelay = Math.min(5000, retryDelay * 2);
  }

  function connect() {
    if (port || suspended) return;
    let connection;
    try { connection = browser.runtime.connectNative('consent'); }
    catch (_) { retry(); return; }
    port = connection;
    connection.onMessage.addListener(m => {
      if (port !== connection || typeof m.hide !== 'boolean') return;
      retryDelay = 100;
      configure(m.hide);
    });
    connection.onDisconnect.addListener(() => {
      if (port !== connection) return;
      port = null;
      retry();
    });
  }

  window.addEventListener('pagehide', () => {
    suspended = true;
    stop();
    if (retryTimer !== null) clearTimeout(retryTimer);
    retryTimer = null;
    const old = port;
    port = null;
    old?.disconnect();
  });
  window.addEventListener('pageshow', () => { suspended = false; connect(); });
  connect();
  if (document.body) start();
  else document.addEventListener('DOMContentLoaded', start, { once: true });
})();
