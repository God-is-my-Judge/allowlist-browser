// Built into the Allowlist Browser. Runs in each page's top frame, in the extension's own
// isolated world: the page can't see it or call it. It reads the page only when the app asks
// (Reader view, tab management and Find across tabs) and answers the app alone. It makes no
// requests and changes nothing on the page.
'use strict';

let port = null;
let connectedPage = true;
let reconnectTimer = null;
let failures = 0;

// A preview reply carries the decision and page identity. Never send a form value.
let edited = false;
for (const name of ['beforeinput', 'input', 'change', 'submit']) {
  document.addEventListener(name, () => { edited = true; }, true);
}

function visible(el) {
  return el.getClientRects().length && getComputedStyle(el).visibility === 'visible';
}

function signInOrPayment() {
  return /(?:^|\/)(?:sign[-_]?in|log[-_]?in|checkout|payment|password|authenticate)(?:[./]|$)/i.test(location.pathname);
}

function previewAllowed() {
  if (edited || !document.body || signInOrPayment()) return false;
  const active = document.activeElement;
  if (active && (active.isContentEditable || active.matches('input, textarea, select, iframe'))) return false;
  for (const el of document.querySelectorAll('input, textarea, [contenteditable], [role="textbox"], iframe')) {
    if (!visible(el)) continue;
    // A subscription form below an article isn't part of the opening picture.
    const rect = el.getBoundingClientRect();
    if (rect.bottom <= 0 || rect.top >= innerHeight || rect.right <= 0 || rect.left >= innerWidth) continue;
    if (el.isContentEditable || el.matches('textarea, [role="textbox"], iframe')) return false;
    if (el.tagName !== 'INPUT') continue;
    if (['hidden', 'submit', 'reset', 'button', 'image', 'checkbox', 'radio', 'range', 'color'].includes(el.type)) continue;
    if (['password', 'email', 'tel', 'file'].includes(el.type) ||
        /username|password|one-time-code|cc-|transaction-/i.test(el.autocomplete || '') || el.value) return false;
  }
  return true;
}

function retryConnection() {
  if (!connectedPage || failures >= 5) return;
  reconnectTimer = setTimeout(connect, 100 * (2 ** failures++));
}

function connect() {
  if (port || !connectedPage) return;
  try {
    port = browser.runtime.connectNative('page');
  } catch (e) {
    port = null;
    retryConnection();
    return;
  }
  const connected = port;
  port.onDisconnect.addListener(() => {
    if (port !== connected) return;
    port = null;
    retryConnection();
  });
  port.onMessage.addListener(answer);
}

function answer(m) {
  if (!m || typeof m.id !== 'number') return;
  let reply;
  try {
    if (m.ask === 'reader' || m.ask === 'automaticReader') {
      reply = Object.assign({ id: m.id, url: location.href }, reader(m.ask === 'automaticReader'));
    }
    else if (m.ask === 'preview') reply = { id: m.id, url: location.href, allowed: previewAllowed() };
    // Prefer keeping an edited page in memory. Never return the fields or their contents.
    else if (m.ask === 'edited') reply = { id: m.id, edited };
    else if (m.ask === 'text') reply = { id: m.id, url: location.href, text: plainText() };
    else if (m.ask === 'linkTitle' && typeof m.link === 'string') {
      const link = [...document.links].find(a => a.href === m.link);
      const title = link && (link.title || link.getAttribute('aria-label') || link.textContent);
      reply = { id: m.id, title: (title || '').trim().slice(0, 1024) };
    }
    else return;
  } catch (e) {
    reply = { id: m.id, url: location.href, error: String(e) };
  }
  if (port) port.postMessage(reply);
}

// A page kept for Back is frozen with its port closed; connect again when it shows.
window.addEventListener('pagehide', () => {
  connectedPage = false;
  clearTimeout(reconnectTimer);
  if (port) { port.disconnect(); port = null; }
});
window.addEventListener('pageshow', e => {
  if (e.persisted) { connectedPage = true; failures = 0; connect(); }
});
connect();

// ---- reading the page --------------------------------------------------------------------

const MAX_CHARS = 160000;
const MAX_TEXT = 500000;
const MAX_ELEMENTS = 60000;

// Never text to read.
const SKIP_TAGS = new Set(['SCRIPT', 'STYLE', 'NOSCRIPT', 'TEMPLATE', 'SVG', 'CANVAS', 'IFRAME', 'FRAME',
  'OBJECT', 'EMBED', 'VIDEO', 'AUDIO', 'IMG', 'PICTURE', 'INPUT', 'TEXTAREA', 'SELECT', 'BUTTON', 'OPTION',
  'DIALOG', 'HEAD', 'TITLE', 'META', 'LINK']);
// The site around an article, and its controls, left out of Reader view (not out of a search).
const AROUND_TAGS = new Set(['NAV', 'ASIDE', 'FORM', 'FOOTER', 'MENU', 'LABEL', 'FIELDSET']);
const AROUND_ROLES = new Set(['navigation', 'banner', 'contentinfo', 'complementary', 'search', 'menu',
  'menubar', 'toolbar', 'dialog', 'alertdialog', 'tablist', 'tooltip', 'button', 'tab']);

// Run flags (the app reads the same numbers).
const BOLD = 1, ITALIC = 2, SUP = 4, SUB = 8, MONO = 16;

function isBlock(display) {
  return !display.startsWith('inline') && display !== 'contents' && display !== 'none' && display !== 'ruby-text';
}

// Part of the site rather than the article: menus, forms, the site's own header, and links
// with no address (buttons in all but name).
function around(el) {
  if (AROUND_TAGS.has(el.tagName) || AROUND_ROLES.has(el.getAttribute('role') || '')) return true;
  if (el.tagName === 'A' && !el.hasAttribute('href')) return true;
  return el.tagName === 'HEADER' && !el.closest('article, main, [role="main"]');
}

// Text kept only for screen readers ("Skip to content", a "Verse 8" label).
function screenReaderOnly(el, cs) {
  return cs.position === 'absolute' && el.offsetWidth <= 1 && el.offsetHeight <= 1;
}

// A quoted string the page's style puts before or after an element (some show verse numbers so).
function generated(el, which) {
  const c = getComputedStyle(el, which).content;
  if (!c || c === 'none' || c === 'normal') return '';
  const m = /^"((?:[^"\\]|\\.)*)"$/.exec(c);
  return m ? m[1].replace(/\\(.)/g, '$1') : '';
}

function transformed(text, how) {
  if (how === 'uppercase') return text.toUpperCase();
  if (how === 'lowercase') return text.toLowerCase();
  if (how === 'capitalize') return text.replace(/(^|[\s (“"'‘-])(\p{L})/gu, (m, a, b) => a + b.toUpperCase());
  return text;
}

class Reading {
  constructor(article) {
    this.article = article;      // Reader view (leave out the site around it) or a search (all of it)
    // [{k: kind, g: 1 when the page leaves space above it, r: [{t: text, s: size in px, f: flags}]}]:
    // objects, as the app's bridge takes only lists of one type.
    this.blocks = [];
    this.vspace = 0;             // the page's margins and padding since the last block
    this.runs = [];
    this.carry = null;           // a verse number on its own, for the start of the next block
    this.kinds = [];             // the open blocks' kinds, innermost last
    this.marker = '';            // a list item's bullet or number, for its first line
    this.space = true;           // the text so far ends in a space (or nothing)
    this.gap = false;            // the page shows a gap here (margin, padding, a raised number)
    this.chars = 0;
    this.elements = 0;
    this.full = false;
    this.at = -1;                // the first block on screen, when the page is scrolled down
    this.scrolled = window.scrollY > 40;
    this.blockEl = null;
    this.looks = new Map();
  }

  kind() {
    for (let i = this.kinds.length - 1; i >= 0; i--) if (this.kinds[i] !== 'p') return this.kinds[i];
    return 'p';
  }

  flush() {
    // Trim the trailing space; drop a block with no words.
    while (this.runs.length) {
      const last = this.runs[this.runs.length - 1];
      last.t = last.t.replace(/[ \t]+$/, '');
      if (last.t) break;
      this.runs.pop();
    }
    if (this.runs.length) {
      const text = this.runs.map(r => r.t).join('');
      // A verse number set apart from its line (raised, or a bare number): it starts the next block.
      if (this.article && text.length <= 4 && /^[0-9]+[:.]?[0-9]*$/.test(text) && this.kind() !== 'h') {
        const raised = this.runs.every(r => r.f & SUP);
        this.carry = raised ? this.runs : this.runs.concat([{ t: ' ', s: this.runs[0].s, f: 0 }]);
      } else {
        if (this.at < 0 && this.scrolled && this.blockEl) {
          const r = this.blockEl.getBoundingClientRect();
          if (r.bottom > 0) this.at = this.blocks.length;
        }
        this.blocks.push({ k: this.kind(), g: this.vspace >= 6 ? 1 : 0, r: this.runs });
        this.vspace = 0;
      }
    }
    this.runs = [];
    this.space = true;
    this.gap = false;
  }

  finish() {
    this.flush();
    if (this.carry) this.blocks.push({ k: 'p', g: 1, r: this.carry });
    this.carry = null;
  }

  push(text, px, flags) {
    const last = this.runs[this.runs.length - 1];
    if (last && last.s === px && last.f === flags) last.t += text;
    else this.runs.push({ t: text, s: px, f: flags });
  }

  add(text, l, flags) {
    if (this.full) return;
    // Icon fonts draw their pictures with private-use characters: boxes anywhere else.
    text = text.replace(/[-]/g, '');
    if (!l.pre) text = text.replace(/[ \t\n\r\f]+/g, ' ');
    if (!l.pre && this.space && text[0] === ' ') text = text.slice(1);
    if (!text) return;
    text = transformed(text, l.transform);
    if (this.gap && !this.space && !/^\s/.test(text)) text = ' ' + text;
    this.gap = false;
    if (this.runs.length === 0) {
      if (this.marker) {
        this.runs.push({ t: this.marker, s: l.px, f: flags & ~(SUP | SUB) });
        this.marker = '';
      }
      if (this.carry) {
        this.runs.push(...this.carry);
        this.carry = null;
      }
    }
    if (l.smallCaps) {
      // Small capitals (as in "LORD"): capitals as they are, the rest as smaller capitals.
      for (const part of text.match(/\p{Lu}+|[^\p{Lu}]+/gu) || []) {
        const lower = !/\p{Lu}/u.test(part) && /\p{Ll}/u.test(part);
        this.push(lower ? part.toUpperCase() : part, lower ? Math.round(l.px * 8) / 10 : l.px, flags);
      }
    } else this.push(text, l.px, flags);
    this.space = /\s$/.test(text);
    this.chars += text.length;
    if (this.chars > (this.article ? MAX_CHARS : MAX_TEXT)) this.full = true;
  }

  // How an element's own text looks (cached: siblings share their parent's).
  look(el) {
    let l = this.looks.get(el);
    if (!l) {
      const cs = getComputedStyle(el);
      let f = 0;
      if (parseInt(cs.fontWeight, 10) >= 600) f |= BOLD;
      if (cs.fontStyle !== 'normal') f |= ITALIC;
      if (/mono|courier|consolas/i.test(cs.fontFamily) || el.closest('pre, code, kbd, samp')) f |= MONO;
      const caps = cs.fontVariantCaps || '';
      l = { px: Math.round(parseFloat(cs.fontSize) * 10) / 10, flags: f, pre: /^pre/.test(cs.whiteSpace),
        shown: cs.visibility === 'visible', transform: cs.textTransform,
        smallCaps: caps === 'small-caps' || caps === 'all-small-caps' };
      this.looks.set(el, l);
    }
    return l;
  }

  walk(node, flags) {
    if (this.full) return;
    if (node.nodeType === Node.TEXT_NODE) {
      const parent = node.parentElement;
      if (!parent) return;
      const l = this.look(parent);
      if (l.shown) this.add(node.data, l, flags | l.flags);
      return;
    }
    if (node.nodeType !== Node.ELEMENT_NODE) return;
    const el = node;
    if (++this.elements > MAX_ELEMENTS) { this.full = true; return; }
    if (SKIP_TAGS.has(el.tagName)) return;
    if (el.tagName === 'BR') { this.flush(); return; }
    const cs = getComputedStyle(el);
    if (cs.display === 'none') return;
    if (this.article && around(el)) return;
    if (screenReaderOnly(el, cs)) return;

    const block = isBlock(cs.display);
    const valign = cs.verticalAlign;
    const px = parseFloat(cs.fontSize);
    const parentPx = el.parentElement ? parseFloat(getComputedStyle(el.parentElement).fontSize) : px;
    let own = 0;
    if (el.tagName === 'SUP' || valign === 'super' || parseFloat(valign) > 0 ||
      (cs.position === 'relative' && parseFloat(cs.top) < -1 && px < parentPx)) own |= SUP;
    else if (el.tagName === 'SUB' || valign === 'sub' || parseFloat(valign) < 0) own |= SUB;
    const raised = own !== 0;
    const boxy = cs.display === 'inline-block' || cs.display === 'inline-flex' || cs.display === 'inline-grid';
    const gapBefore = !block && (boxy || parseFloat(cs.marginLeft) > 0.5 || parseFloat(cs.paddingLeft) > 0.5);
    const gapAfter = !block && (boxy || parseFloat(cs.marginRight) > 0.5 || parseFloat(cs.paddingRight) > 0.5);

    if (block) {
      this.flush();
      this.vspace += parseFloat(cs.marginTop) + parseFloat(cs.paddingTop);
      const tag = el.tagName;
      let kind = 'p';
      if (/^H[1-6]$/.test(tag) || el.getAttribute('role') === 'heading') kind = 'h';
      else if (tag === 'LI' || cs.display === 'list-item') kind = 'li';
      else if (tag === 'BLOCKQUOTE') kind = 'q';
      else if (tag === 'PRE') kind = 'pre';
      this.kinds.push(kind);
      this.blockEl = el;
      if (kind === 'li') this.marker = this.listMarker(el, cs);
    } else if (gapBefore || (!this.article && raised)) this.gap = true;

    const l = this.look(el);
    const before = l.shown ? generated(el, '::before') : '';
    if (before) this.add(before, l, flags | own | l.flags);
    for (let child = el.firstChild; child; child = child.nextSibling) this.walk(child, flags | own);
    const after = l.shown ? generated(el, '::after') : '';
    if (after) this.add(after, l, flags | own | l.flags);

    if (block) {
      this.flush();
      this.vspace += parseFloat(cs.marginBottom) + parseFloat(cs.paddingBottom);
      this.kinds.pop();
      this.marker = '';
    } else if (gapAfter || (!this.article && raised)) this.gap = true;
  }

  listMarker(el, cs) {
    const type = cs.listStyleType;
    if (!type || type === 'none') return '';
    if (/decimal|numeric/.test(type) && el.parentElement) {
      const list = el.parentElement;
      let n = list.tagName === 'OL' && list.hasAttribute('start') ? parseInt(list.getAttribute('start'), 10) || 1 : 1;
      for (let s = list.firstElementChild; s && s !== el; s = s.nextElementSibling) if (s.tagName === 'LI') n++;
      return n + '. ';
    }
    return '• ';
  }
}

// How much reading text each element holds: visible text outside links, menus and controls.
function readingText(root) {
  const amount = new Map();
  let elements = 0;
  function count(el) {
    if (++elements > MAX_ELEMENTS || SKIP_TAGS.has(el.tagName) || around(el)) return 0;
    const cs = getComputedStyle(el);
    if (cs.display === 'none' || screenReaderOnly(el, cs)) return 0;
    const link = el.tagName === 'A';
    let n = 0;
    for (let c = el.firstChild; c; c = c.nextSibling) {
      if (c.nodeType === Node.TEXT_NODE) { if (!link && cs.visibility === 'visible') n += c.data.trim().length; }
      else if (c.nodeType === Node.ELEMENT_NODE) n += link ? 0 : count(c);
    }
    amount.set(el, n);
    return n;
  }
  count(root);
  return amount;
}

// The article: from the whole page, step into the part that holds most of the reading text
// (four fifths or more), stopping at an <article> or <main>.
function articleRoot(automatic) {
  const body = document.body;
  if (!body) return null;
  const amount = readingText(body);
  // Avoid opening over menus and link collections with little prose.
  if (automatic && (amount.get(body) || 0) < 100) {
    // A single short verse can still be the entire article.
    const passage = [...body.querySelectorAll('article, main p, [role="main"] p')]
      .find(el => (amount.get(el) || 0) >= 32);
    if (!passage) return null;
  }
  let root = body;
  for (;;) {
    if (root !== body && root.matches('article, main, [role="main"]')) break;
    const all = amount.get(root) || 0;
    let into = null;
    for (let c = root.firstElementChild; c; c = c.nextElementSibling) {
      if ((amount.get(c) || 0) >= all * 0.8) { into = c; break; }
    }
    if (!into || all < 200) break;
    root = into;
  }
  return root;
}

function reader(automatic = false) {
  if (automatic && document.body) {
    // A form or video is an explicit refusal. An empty article may still be rendering.
    const active = document.activeElement;
    if (edited || signInOrPayment() || (active && (active.isContentEditable || active.matches('input, textarea, select'))))
      return { blocks: [], base: 16 };
    for (const el of document.body.querySelectorAll('video, input[type="password"], input[type="email"], ' +
        'input[autocomplete~="username"], input[autocomplete~="one-time-code"], input[autocomplete*="cc-"]')) {
      if (el.type === 'email' && el.closest('aside, footer, [role="complementary"]') &&
          !el.closest('dialog, [role="dialog"]') && document.querySelector('article, main, [role="main"]')) continue;
      if (visible(el)) return { blocks: [], base: 16 };
    }
  }
  const root = articleRoot(automatic);
  if (!root) return { blocks: [], base: 16, pending: automatic };
  let r = new Reading(true);
  r.walk(root, 0);
  r.finish();
  if (root !== document.body && r.chars < 200) {
    r = new Reading(true);
    r.walk(document.body, 0);
    r.finish();
  }
  // The body text's size: the size most of the text is in.
  const weight = new Map();
  for (const b of r.blocks) if (b.k !== 'h') for (const run of b.r) {
    if (run.f & (SUP | SUB)) continue;
    weight.set(run.s, (weight.get(run.s) || 0) + run.t.length);
  }
  let base = 16, most = 0;
  for (const [px, n] of weight) if (n > most) { base = px; most = n; }
  return { blocks: r.blocks, base, at: r.at, full: r.full, pending: automatic && !r.blocks.length };
}

// The whole page's visible text, blocks on their own lines, with a space wherever the page
// shows a gap (so a raised verse number doesn't run into the next word).
function plainText() {
  if (!document.body) return '';
  const r = new Reading(false);
  r.walk(document.body, 0);
  r.flush();
  return r.blocks.map(b => b.r.map(x => x.t).join('')).join('\n');
}
