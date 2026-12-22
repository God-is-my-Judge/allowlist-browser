const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const { runInNewContext } = require('node:vm');

const script = readFileSync(join(__dirname, '../../main/assets/guard/oled.js'), 'utf8');
const marker = 'data-allowlist-oled-solid';

function fixture(colors, { beforeRoot = false, failedConnections = 0 } = {}) {
  const idle = new Map();
  let nextId = 0;
  let notify;
  const connections = [];
  const timers = new Map();
  let reads = 0;
  function element(color) {
    const attrs = new Set();
    return {
      localName: 'div', namespaceURI: 'http://www.w3.org/1999/xhtml', nodeType: 1, isConnected: true,
      color, image: 'none', getAnimations() { return this.animations || []; }, hasAttribute: k => attrs.has(k), setAttribute: k => attrs.add(k),
      removeAttribute: k => attrs.delete(k),
    };
  }
  const root = element('rgba(0, 0, 0, 0)');
  const elements = colors.map(element);
  function events() {
    const listeners = new Map();
    return {
      addEventListener(type, fn) {
        if (!listeners.has(type)) listeners.set(type, new Set());
        listeners.get(type).add(fn);
      },
      removeEventListener(type, fn) { listeners.get(type)?.delete(fn); },
      emit(type, event = {}) { for (const fn of listeners.get(type) || []) fn({ type, ...event }); },
    };
  }
  const window = events();
  window.navigation = events();
  const document = {
    ...events(), hidden: false, documentElement: beforeRoot ? null : root,
    querySelectorAll: () => [root, ...elements].filter(el => el.hasAttribute(marker)),
    createTreeWalker(node) {
      const children = node === root ? elements.slice() : [];
      return { nextNode: () => children.shift() };
    },
  };
  function connectNative() {
    if (failedConnections > 0) { failedConnections--; throw new Error('not ready'); }
    const port = {
      onMessage: { addListener(fn) { port.configure = fn; } },
      onDisconnect: { addListener(fn) { port.disconnect = fn; } },
    };
    connections.push(port);
    return port;
  }
  const context = {
    document, window, Node: { ELEMENT_NODE: 1 }, NodeFilter: { SHOW_ELEMENT: 1 },
    browser: { runtime: { connectNative } },
    setTimeout(fn) { timers.set(++nextId, fn); return nextId; },
    clearTimeout(id) { timers.delete(id); },
    MutationObserver: class { constructor(fn) { notify = fn; } observe() {} disconnect() {} },
    requestIdleCallback(fn) { idle.set(++nextId, fn); return nextId; },
    cancelIdleCallback(id) { idle.delete(id); },
    getComputedStyle(el) {
      reads++;
      return { backgroundColor: el.hasAttribute(marker) ? 'rgb(0, 0, 0)' : el.color, backgroundImage: el.image, transitionDuration: el.duration || '0s' };
    },
  };
  runInNewContext(script, context);
  function drain() {
    while (idle.size) {
      const [id, fn] = idle.entries().next().value;
      idle.delete(id);
      fn({ timeRemaining: () => 25 });
    }
  }
  return { elements, root, window, document, drain, connections,
    set: cutoff => { connections.at(-1).configure({ cutoff }); drain(); },
    repeatScript() { runInNewContext(script, context); },
    addRoot() {
      document.documentElement = root;
      notify([{ type: 'childList', target: document, addedNodes: [root], removedNodes: [] }]);
      drain();
    },
    runTimer() {
      const [id, fn] = timers.entries().next().value;
      timers.delete(id); fn();
    },
    update: el => { notify([{ type: 'attributes', target: el, attributeName: 'class' }]); drain(); },
    marked: () => elements.map(e => e.hasAttribute(marker)), reads: () => reads };
}

test('OLED cutoff is strict in every channel and excludes images and translucent fills', () => {
  const page = fixture(['rgb(47, 47, 47)', 'rgb(47, 48, 1)', 'rgb(0, 0, 178)',
    'rgba(10, 10, 10, 0.5)', 'rgb(12, 13, 14)', 'rgb(128, 128, 128)']);
  page.elements[4].image = 'linear-gradient(black, white)';
  assert.equal(page.reads(), 0);
  page.set(48);
  assert.deepEqual(page.marked(), [true, false, false, false, false, false]);
  page.set(128);
  assert.deepEqual(page.marked(), [true, true, false, false, false, false]);
  page.set(1);
  assert.deepEqual(page.marked(), Array(6).fill(false));
});

test('live site changes and disabling the option reveal the site’s latest colors', () => {
  const page = fixture(['rgb(10, 12, 14)', 'rgb(18, 20, 22)']);
  page.set(48);
  page.elements[0].color = 'rgb(150, 151, 152)';
  page.update(page.elements[0]);
  assert.deepEqual(page.marked(), [false, true]);
  page.elements[0].color = 'rgb(14, 15, 16)';
  page.update(page.elements[0]);
  assert.deepEqual(page.marked(), [true, true]);
  page.set(0);
  assert.deepEqual(page.marked(), [false, false]);
  assert.equal(page.elements[0].color, 'rgb(14, 15, 16)');
});

test('a document that connects before the parser creates its root gets the filter on first load', () => {
  const page = fixture(['rgb(30, 33, 36)'], { beforeRoot: true });
  page.set(48);
  page.root.color = 'rgb(30, 33, 36)';
  page.addRoot();
  assert.ok(page.root.hasAttribute(marker));
  assert.ok(page.root.hasAttribute('data-allowlist-oled-enabled'));
  assert.deepEqual(page.marked(), [true]);
  page.repeatScript();
  assert.equal(page.connections.length, 1);
});

test('same-document links and finished background transitions resample the site colors', () => {
  const page = fixture(['rgb(100, 100, 100)', 'rgb(100, 100, 100)']);
  page.set(48);
  page.elements[0].color = 'rgb(34, 36, 38)';
  page.window.emit('hashchange'); page.drain();
  assert.deepEqual(page.marked(), [true, false]);
  page.elements[1].color = 'rgb(32, 34, 38)';
  page.document.emit('transitionend', { target: page.elements[1], propertyName: 'background-color' });
  page.drain();
  assert.deepEqual(page.marked(), [true, true]);
});

test('night reading stays black across chapter changes and switching tabs mid-transition', () => {
  const night = 'rgb(20, 22, 26)';
  const day = 'rgb(252, 252, 251)';
  const page = fixture([night, day]);
  const panel = page.elements[1];
  page.set(90);
  assert.deepEqual(page.marked(), [true, false]);

  // The first read may catch a pale intermediate color as the reader changes to Night.
  panel.color = 'rgb(155, 156, 157)';
  page.update(panel);
  panel.color = night;
  page.document.emit('transitionend', { target: panel, propertyName: 'background-color' });
  page.drain();
  assert.deepEqual(page.marked(), [true, true]);

  // A new chapter in the same document can replace the marked panel with an unmarked one.
  panel.removeAttribute(marker);
  page.window.navigation.emit('currententrychange');
  page.drain();
  assert.deepEqual(page.marked(), [true, true]);

  page.document.hidden = true;
  page.document.emit('visibilitychange');
  const before = page.reads();
  panel.removeAttribute(marker);
  page.window.emit('popstate');
  page.document.emit('transitionend', { target: panel, propertyName: 'background-color' });
  page.drain();
  assert.equal(page.reads(), before);
  page.document.hidden = false;
  page.document.emit('visibilitychange');
  page.drain();
  assert.deepEqual(page.marked(), [true, true]);
  assert.equal(page.connections.length, 1);

  page.set(0);
  page.window.navigation.emit('currententrychange');
  page.drain();
  assert.deepEqual(page.marked(), [false, false]);
});

test('restored pages and transient native disconnects recover without a reload', () => {
  const page = fixture(['rgb(20, 20, 20)'], { failedConnections: 1 });
  page.runTimer(); page.set(48);
  const first = page.connections[0];
  first.disconnect(); page.runTimer();
  page.set(0);
  first.configure({ cutoff: 48 });
  assert.deepEqual(page.marked(), [false]);
  page.set(48);
  page.window.emit('pagehide', { persisted: true });
  page.elements[0].color = 'rgb(105, 105, 105)';
  page.window.emit('pageshow', { persisted: true }); page.set(48);
  assert.deepEqual(page.marked(), [false]);
});

test('Gecko injects the user stylesheet with the script on new documents and child frames', () => {
  const manifest = JSON.parse(readFileSync(join(__dirname, '../../main/assets/guard/manifest.json'), 'utf8'));
  const entries = manifest.content_scripts.filter(s => s.js?.includes('oled.js'));
  assert.ok(entries.some(s => s.run_at === 'document_start'));
  assert.ok(entries.some(s => s.all_frames && s.match_about_blank));
  for (const s of entries) {
    assert.deepEqual(s.css, ['oled.css']);
    assert.equal(s.css_origin, 'user');
  }
});

test('rescanning a blackened panel reads the site transition destination', () => {
  const page = fixture(['rgb(38, 38, 38)']);
  page.set(48);
  const panel = page.elements[0];
  panel.color = 'rgb(0, 0, 0)';
  panel.duration = '0.7s';
  let destination = 'rgb(38, 38, 38)';
  panel.animations = [{ transitionProperty: 'background-color', effect: {
    getKeyframes: () => [{ backgroundColor: 'rgb(0, 0, 0)' }, { backgroundColor: destination }],
  } }];
  page.update(panel);
  assert.deepEqual(page.marked(), [true]);
  destination = 'rgb(180, 180, 180)';
  page.update(panel);
  assert.deepEqual(page.marked(), [false]);
});
