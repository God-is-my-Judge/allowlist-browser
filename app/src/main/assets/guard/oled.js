// Each website frame receives only a gray cutoff from the app. Nothing about the document is sent back.
(() => {
  'use strict';
  // The top document starts while parsing. The end registration also covers child and blank
  // frames, which Firefox can skip at document_start. Both share one isolated world per frame.
  if (globalThis.allowlistOledInitialized) return;
  globalThis.allowlistOledInitialized = true;
  const marker = 'data-allowlist-oled-solid';
  const selector = '[' + marker + ']';
  const active = 'data-allowlist-oled-enabled';
  const rule = selector + ' { background-color: #000 !important; }';
  const html = 'http://www.w3.org/1999/xhtml';
  const media = new Set(['img', 'picture', 'video', 'canvas', 'object', 'embed', 'iframe', 'svg']);
  let cutoff = 0;
  let port = null;
  let idle = null;
  let walker = null;
  const roots = new Set();
  const observed = new Map();
  const converted = new Map();
  let converter;

  // CSSOM normally returns rgb()/rgba(). Convert modern colors such as oklch() into sRGB
  // once per distinct value. Only our solid swatch is drawn, never a site's pixels.
  function brightestChannel(color) {
    const rgb = /^rgb\((\d+), (\d+), (\d+)\)$/.exec(color);
    if (rgb) return Math.max(+rgb[1], +rgb[2], +rgb[3]);
    if (color.startsWith('rgba(')) return -1; // a translucent layer must keep its compositing
    if (color.includes('/') && !/\/\s*(?:1(?:\.0+)?|100%)\s*\)$/.test(color)) return -1;
    if (converted.has(color)) return converted.get(color);
    let value = -1;
    try {
      converter ??= new OffscreenCanvas(1, 1).getContext('2d', { willReadFrequently: true });
      converter.clearRect(0, 0, 1, 1);
      converter.fillStyle = color;
      converter.fillRect(0, 0, 1, 1);
      const [r, g, b, a] = converter.getImageData(0, 0, 1, 1).data;
      if (a === 255) value = Math.max(r, g, b);
    } catch (_) { /* Keep the original if Gecko cannot convert this color. */ }
    if (converted.size >= 128) converted.clear();
    converted.set(color, value);
    return value;
  }

  function queue(root) {
    if (!cutoff || !root || !root.isConnected || document.hidden) return;
    // Coalesce a burst of changes instead of retaining an unbounded list of dirty subtrees.
    if (roots.size >= 128) root = document.documentElement;
    if (root === document.documentElement) roots.clear();
    if (!roots.has(document.documentElement)) roots.add(root);
    if (idle === null) idle = requestIdleCallback(scan, { timeout: 100 });
  }

  function scan(deadline) {
    idle = null;
    if (!cutoff || document.hidden) return;
    const batch = [];
    do {
      if (!walker) {
        const root = roots.values().next().value;
        if (!root) break;
        roots.delete(root);
        if (!root.isConnected) continue;
        walker = document.createTreeWalker(root, NodeFilter.SHOW_ELEMENT);
        if (root.nodeType === Node.ELEMENT_NODE) batch.push(root);
      }
      const next = walker.nextNode();
      if (next) batch.push(next); else walker = null;
    } while (batch.length < 160 && (batch.length < 12 || deadline.timeRemaining() > 2));

    applyColors(batch);
    if (idle === null && (walker || roots.size)) idle = requestIdleCallback(scan, { timeout: 100 });
  }

  function applyColors(batch) {
    // Read the site's current cascade, including any changes since the last visit. Group all
    // writes before/after the reads so layout is never recomputed once per element.
    const previouslyDark = new Set(batch.filter(el => el.hasAttribute(marker)));
    for (const el of previouslyDark) el.removeAttribute(marker);
    const dark = [];
    for (const el of batch) {
      if (!el.isConnected || el.namespaceURI !== html || media.has(el.localName)) continue;
      if (el.shadowRoot) {
        if (observed.has(el.shadowRoot)) queue(el.shadowRoot); else watch(el.shadowRoot);
      }
      const css = getComputedStyle(el);
      if (css.backgroundImage !== 'none') continue;
      let color = css.backgroundColor;
      if (previouslyDark.has(el) && css.transitionDuration !== '0s') {
        // Removing our override can itself start a transition away from black. Its destination
        // is the site's current color. Sampling the first frame would undo a correct marking.
        const transition = el.getAnimations().find(a =>
          a.transitionProperty === 'background-color' && !a.effect?.pseudoElement);
        if (transition) color = transition.effect.getKeyframes().at(-1)?.backgroundColor ?? color;
      }
      const shade = brightestChannel(color);
      if (shade > 0 && shade < cutoff) dark.push(el);
    }
    for (const el of dark) el.setAttribute(marker, '');
  }

  function styleNode(el) { return el?.localName === 'style' || el?.localName === 'link'; }

  function mutations(records) {
    let detached = false;
    let refreshPage = false;
    for (const r of records) {
      if (r.attributeName === marker) continue;
      if (r.attributeName === active) {
        if (r.target === document.documentElement && !r.target.hasAttribute(active)) refreshPage = true;
        continue;
      }
      const el = r.target.nodeType === Node.ELEMENT_NODE ? r.target : r.target.parentElement;
      if (styleNode(el)) { refreshPage = true; continue; }
      if (r.type === 'attributes') { queue(el); continue; }
      if (r.type !== 'childList') continue;
      if (r.removedNodes.length) detached = true;
      for (const node of [...r.addedNodes, ...r.removedNodes]) {
        if (styleNode(node) || node === document.documentElement || node === document.body) refreshPage = true;
      }
      for (const node of r.addedNodes) if (node.nodeType === Node.ELEMENT_NODE) queue(node);
    }
    if (refreshPage) refresh();
    if (detached) for (const [root, entry] of observed) {
      if (root.host && !root.host.isConnected) unwatch(root, entry);
    }
  }

  function watch(root) {
    const observer = new MutationObserver(mutations);
    let sheet;
    if (root.host) {
      sheet = new CSSStyleSheet();
      sheet.replaceSync(rule);
      root.adoptedStyleSheets = [...root.adoptedStyleSheets, sheet];
    }
    observed.set(root, { observer, sheet });
    observer.observe(root, { attributes: true, childList: true, characterData: true, subtree: true });
    queue(root.host ? root : document.documentElement);
  }

  function unwatch(root, { observer, sheet }) {
    observer.disconnect();
    if (sheet) root.adoptedStyleSheets = root.adoptedStyleSheets.filter(s => s !== sheet);
    for (const el of root.querySelectorAll(selector)) el.removeAttribute(marker);
    observed.delete(root);
  }

  function refresh() {
    const root = document.documentElement;
    if (!cutoff || document.hidden || !root) return;
    if (!root.hasAttribute(active)) root.setAttribute(active, '');
    // These usually paint the viewport. Don't leave them behind a long DOM walk or slow resources.
    applyColors(document.body ? [root, document.body] : [root]);
    queue(root);
  }
  function stateChange(e) {
    if (e.type === 'load') { if (styleNode(e.target)) refresh(); }
    else if (e.type === 'transitionend') {
      // Recheck the final site color when our first scan landed halfway through a CSS transition.
      if (e.propertyName === 'background-color' && !e.target.hasAttribute(marker)) queue(e.target);
    } else queue(e.target);
  }
  const events = ['focusin', 'focusout', 'pointerover', 'pointerout', 'change', 'load', 'animationend', 'transitionend'];

  function configure(value) {
    if (value === cutoff) return;
    const wasOn = cutoff !== 0;
    cutoff = value;
    if (cutoff) {
      if (!wasOn) {
        watch(document);
        for (const name of events) document.addEventListener(name, stateChange, true);
        window.addEventListener('resize', refresh);
        window.addEventListener('hashchange', refresh);
        window.addEventListener('popstate', refresh);
        window.navigation?.addEventListener('currententrychange', refresh);
        document.addEventListener('DOMContentLoaded', refresh);
        document.addEventListener('visibilitychange', refresh);
      }
      refresh();
    } else {
      document.documentElement?.removeAttribute(active);
      if (idle !== null) cancelIdleCallback(idle);
      idle = null; walker = null; roots.clear();
      for (const [root, entry] of observed) unwatch(root, entry);
      for (const name of events) document.removeEventListener(name, stateChange, true);
      window.removeEventListener('resize', refresh);
      window.removeEventListener('hashchange', refresh);
      window.removeEventListener('popstate', refresh);
      window.navigation?.removeEventListener('currententrychange', refresh);
      document.removeEventListener('DOMContentLoaded', refresh);
      document.removeEventListener('visibilitychange', refresh);
      converted.clear();
      converter = null;
    }
  }

  let suspended = false;
  let retryTimer = null;
  let retryDelay = 100;

  function retry() {
    if (retryTimer !== null || suspended || document.hidden) return;
    retryTimer = setTimeout(() => { retryTimer = null; connect(); }, retryDelay);
    retryDelay = Math.min(5000, retryDelay * 2);
  }

  function connect() {
    if (port || suspended || document.hidden) return;
    let connection;
    try { connection = browser.runtime.connectNative('oled'); }
    catch (_) { retry(); return; }
    port = connection;
    connection.onMessage.addListener(m => {
      if (port !== connection || !Number.isInteger(m.cutoff)) return;
      retryDelay = 100;
      configure(Math.min(128, Math.max(0, m.cutoff)));
    });
    connection.onDisconnect.addListener(() => {
      if (port !== connection) return;
      port = null;
      retry();
    });
  }

  window.addEventListener('pagehide', () => {
    suspended = true;
    if (retryTimer !== null) clearTimeout(retryTimer);
    retryTimer = null;
    const old = port;
    port = null;
    old?.disconnect();
  });
  window.addEventListener('pageshow', () => { suspended = false; connect(); refresh(); });
  document.addEventListener('visibilitychange', connect);
  connect();
})();
