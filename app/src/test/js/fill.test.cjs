const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const { runInNewContext } = require('node:vm');

const script = readFileSync(join(__dirname, '../../main/assets/guard/fill.js'), 'utf8');
const MARK = 'data-allowlist-fill';
const KEEP = 'data-allowlist-pip';
const PATH = 'data-allowlist-fill-path';
const PLACE = 'data-allowlist-place';
const PLACE_PATH = 'data-allowlist-place-path';

function tree(children) {
  const all = [];
  (function walk(list) { for (const c of list) { all.push(c); walk(c.children); } })(children);
  return { querySelectorAll: selector => (selector === 'video' ? all.filter(e => e.localName === 'video') : all) };
}

// A web component's shadow root: its top elements' parent is the root, which knows its host.
function shadowRoot(children) {
  const root = tree(children);
  for (const c of children) { c.parentElement = null; c.parentNode = root; }
  return root;
}

function element(localName, { width = 0, height = 0, paused = true, children = [], shadow = null } = {}) {
  const attrs = new Map();
  const el = {
    localName, width, height, paused, children, openOrClosedShadowRoot: shadow,
    parentElement: null, parentNode: null,
    getBoundingClientRect() { return { width: el.width, height: el.height }; },
    hasAttribute: k => attrs.has(k), getAttribute: k => (attrs.has(k) ? attrs.get(k) : null),
    setAttribute: (k, v) => attrs.set(k, String(v)), removeAttribute: k => attrs.delete(k),
    querySelectorAll: selector => tree(children).querySelectorAll(selector),
  };
  for (const c of children) { c.parentElement = el; c.parentNode = el; }
  if (shadow) shadow.host = el;
  return el;
}

function fixture({ full = null, refuse = false, frame = null } = {}) {
  const listeners = new Map();
  const connections = [];
  const document = {
    fullscreenElement: full,
    addEventListener(type, fn) { listeners.set(type, [...(listeners.get(type) || []), fn]); },
  };
  // A frame of the video, as the page script copies it: [frame()] rows black at the top and at the
  // bottom, the rest bright; 'black' for a black frame.
  if (frame) {
    document.createElement = () => {
      const canvas = {
        width: 0, height: 0,
        getContext: () => ({
          drawImage() {},
          getImageData(x, y, w, h) {
            const dark = frame();
            const data = new Uint8ClampedArray(w * h * 4);
            for (let row = 0; row < h; row++) {
              const black = dark === 'black' || row < dark || row >= h - dark;
              for (let i = row * w * 4; i < (row + 1) * w * 4; i++) data[i] = black ? 6 : 200;
            }
            return { data };
          },
        }),
      };
      return canvas;
    };
  }
  const ticks = [];
  function connectNative(name) {
    if (refuse) throw new Error('no app');
    const port = {
      name, closed: false,
      onMessage: { addListener(fn) { port.send = fn; } },
      onDisconnect: { addListener(fn) { port.lost = fn; } },
      disconnect() { port.closed = true; },
      posted: [],
      postMessage(m) { port.posted.push(m); },
    };
    connections.push(port);
    return port;
  }
  const resized = [];
  const later = [];
  const window = { dispatchEvent(e) { resized.push(e.type); } };
  class Event { constructor(type) { this.type = type; } }
  runInNewContext(script, {
    document, window, Event, browser: { runtime: { connectNative } },
    requestAnimationFrame: fn => later.push(fn), setTimeout: fn => later.push(fn),
    setInterval: fn => ticks.push(fn), clearInterval: id => { ticks[id - 1] = null; },
  });
  const emit = (type, target) => (listeners.get(type) || []).forEach(fn => fn({ type, target }));
  return {
    connections, emit, resized,
    runLater() { later.splice(0).forEach(fn => fn()); },
    tick() { ticks.filter(Boolean).forEach(fn => fn()); },
    change(el) { document.fullscreenElement = el; emit('fullscreenchange'); },
  };
}

test('connects only while full screen, and marks the shown video as the app says', () => {
  const video = element('video', { width: 1920, height: 1080 });
  const player = element('div', { children: [element('div', { children: [video] })] });
  const f = fixture();
  assert.equal(f.connections.length, 0);
  f.change(player);
  assert.equal(f.connections.length, 1);
  assert.equal(f.connections[0].name, 'fill');
  f.connections[0].send({ fill: true });
  assert.ok(video.hasAttribute(MARK));
  assert.ok(!player.hasAttribute(MARK), 'only the video, never the player around it');
  f.connections[0].send({ fill: false });
  assert.ok(!video.hasAttribute(MARK));
  f.connections[0].send({ fill: 'yes' });
  assert.ok(!video.hasAttribute(MARK), 'only true or false counts');
});

test('a video that is itself full screen is the one marked', () => {
  const video = element('video', { width: 2400, height: 1080 });
  const f = fixture({ full: video });
  f.connections[0].send({ fill: true });
  assert.ok(video.hasAttribute(MARK));
});

test('the playing video is chosen over a larger paused one, and hidden ones never', () => {
  const poster = element('video', { width: 2400, height: 1080 });
  const main = element('video', { width: 1280, height: 720 });
  const hidden = element('video', { paused: false });
  const f = fixture({ full: element('div', { children: [poster, main, hidden] }) });
  f.connections[0].send({ fill: true });
  assert.ok(poster.hasAttribute(MARK), 'nothing plays yet: the largest');
  main.paused = false;
  f.emit('play');
  assert.ok(main.hasAttribute(MARK), 'the one that started playing');
  assert.ok(!poster.hasAttribute(MARK), 'one video at a time');
  assert.ok(!hidden.hasAttribute(MARK));
});

test('a video inside a web component is found', () => {
  const video = element('video', { width: 1920, height: 1080 });
  const inner = element('media-video', { shadow: shadowRoot([video]) });
  const host = element('media-player', { shadow: shadowRoot([inner]) });
  const f = fixture({ full: host });
  f.connections[0].send({ fill: true });
  assert.ok(video.hasAttribute(MARK));
});

test('leaving full screen unmarks the video and closes the connection', () => {
  const video = element('video', { width: 1920, height: 1080 });
  const player = element('div', { children: [video] });
  const f = fixture({ full: player });
  assert.equal(f.connections.length, 1, 'a document already full screen connects at once');
  f.connections[0].send({ fill: true });
  f.change(null);
  assert.ok(!video.hasAttribute(MARK));
  assert.ok(f.connections[0].closed);
  f.change(player);
  assert.equal(f.connections.length, 2, 'a new full screen connects again');
  assert.ok(!video.hasAttribute(MARK), 'and waits for the app to say');
});

test('a lost connection unmarks the video; an old one is ignored', () => {
  const video = element('video', { width: 1920, height: 1080 });
  const player = element('div', { children: [video] });
  const f = fixture({ full: player });
  const first = f.connections[0];
  first.send({ fill: true });
  first.lost();
  assert.ok(!video.hasAttribute(MARK));
  f.change(player);
  const second = f.connections[1];
  first.send({ fill: true });
  assert.ok(!video.hasAttribute(MARK), 'messages on the old connection do nothing');
  second.send({ fill: true });
  assert.ok(video.hasAttribute(MARK));
});

test('without the app, nothing is marked and nothing throws', () => {
  const video = element('video', { width: 1920, height: 1080 });
  const f = fixture({ full: element('div', { children: [video] }), refuse: true });
  f.emit('play');
  assert.equal(f.connections.length, 0);
  assert.ok(!video.hasAttribute(MARK));
});

test('in the small window, the video and what it sits in are kept, and nothing else', () => {
  const video = element('video', { width: 1920, height: 1080, paused: false });
  const upNext = element('div', { children: [element('a')] });
  const buttons = element('div');
  const box = element('div', { children: [video] });
  const player = element('div', { children: [box, buttons, upNext] });
  const root = element('html', { children: [element('body', { children: [player] })] });
  const f = fixture({ full: player });
  const port = f.connections[0];
  port.send({ fill: false, pip: true });
  for (const el of [video, box, player, root.children[0], root]) assert.ok(el.hasAttribute(KEEP));
  for (const el of [buttons, upNext, upNext.children[0]]) assert.ok(!el.hasAttribute(KEEP));
  assert.ok(!video.hasAttribute(MARK), 'the small window alone doesn\'t fill');
  port.send({ fill: true, pip: true });
  assert.ok(video.hasAttribute(MARK) && video.hasAttribute(KEEP));
  port.send({ fill: true, pip: false });
  for (const el of [video, box, player, root]) assert.ok(!el.hasAttribute(KEEP), 'back from the small window, all is shown');
  assert.ok(video.hasAttribute(MARK));
  port.send({ fill: false, pip: 1 });
  assert.ok(!video.hasAttribute(KEEP), 'only true counts');
});

test('zoomed to fill, the elements the video sits in are marked so they can\'t hold it in a smaller box', () => {
  const video = element('video', { width: 1920, height: 1080 });
  const inner = element('media-video', { shadow: shadowRoot([video]) });
  const box = element('div', { children: [inner] });
  const controls = element('div');
  const player = element('div', { children: [box, controls] });
  const root = element('html', { children: [element('body', { children: [player] })] });
  const f = fixture({ full: player });
  const port = f.connections[0];
  port.send({ fill: true });
  for (const el of [inner, box, player, root.children[0], root]) assert.ok(el.hasAttribute(PATH));
  assert.ok(!video.hasAttribute(PATH), 'the video has its own mark');
  assert.ok(!controls.hasAttribute(PATH), 'only the line the video sits in');
  port.send({ fill: false });
  for (const el of [inner, box, player, root]) assert.ok(!el.hasAttribute(PATH), 'the whole picture: the page as it was');
  port.send({ fill: true });
  f.change(null);
  for (const el of [inner, box, player, root]) assert.ok(!el.hasAttribute(PATH), 'and when full screen ends');
});

test('back from the small window, the page measures its player again; not otherwise', () => {
  const video = element('video', { width: 1920, height: 1080, paused: false });
  const player = element('div', { children: [video] });
  const f = fixture({ full: player });
  const port = f.connections[0];
  port.send({ fill: true, pip: false });
  port.send({ fill: false, pip: false });
  f.runLater();
  assert.deepEqual(f.resized, [], 'a pinch is not a change of window');
  port.send({ fill: true, pip: true });
  f.runLater();
  assert.deepEqual(f.resized, []);
  port.send({ fill: true, pip: false });
  f.runLater();
  assert.deepEqual(f.resized, ['resize', 'resize'], 'once at the next frame and once when the window has settled');
});

test('the kept line runs through web components to the page', () => {
  const video = element('video', { width: 1920, height: 1080 });
  const inner = element('media-video', { shadow: shadowRoot([video]) });
  const host = element('media-player', { shadow: shadowRoot([inner]) });
  const page = element('div', { children: [host] });
  const f = fixture({ full: host });
  f.connections[0].send({ fill: false, pip: true });
  for (const el of [video, inner, host, page]) assert.ok(el.hasAttribute(KEEP));
});

test('closing the small window (its close button leaves full screen) shows everything again', () => {
  const video = element('video', { width: 1920, height: 1080 });
  const player = element('div', { children: [video] });
  const f = fixture({ full: player });
  f.connections[0].send({ fill: false, pip: true });
  f.change(null);
  f.connections[0].send({ fill: false, pip: false });
  assert.ok(!video.hasAttribute(KEEP) && !player.hasAttribute(KEEP));
  f.change(player);
  f.connections[1].send({ fill: false, pip: true });
  f.connections[1].lost();
  assert.ok(!video.hasAttribute(KEEP), 'a lost connection too');
});

test('if the page leaves full screen while in the small window, the video stays the only thing shown', () => {
  const video = element('video', { width: 1920, height: 1080, paused: false });
  const upNext = element('div');
  const player = element('div', { children: [video, upNext] });
  const f = fixture({ full: player });
  const port = f.connections[0];
  port.send({ fill: false, pip: true });
  f.change(null);
  assert.ok(!port.closed, 'still connected');
  assert.ok(video.hasAttribute(KEEP) && player.hasAttribute(KEEP) && !upNext.hasAttribute(KEEP));
  port.send({ fill: false, pip: false });
  assert.ok(port.closed, 'the window closed: done');
  assert.ok(!video.hasAttribute(KEEP) && !player.hasAttribute(KEEP));
});

test('the app is told the shown video\'s picture size, again only when it changes', () => {
  const video = element('video', { width: 1920, height: 1080 });
  video.videoWidth = 1280; video.videoHeight = 720;
  const f = fixture({ full: element('div', { children: [video] }) });
  const port = f.connections[0];
  assert.deepEqual(port.posted.map(m => [...m.size]), [[1280, 720]], 'on connecting');
  port.send({ fill: true });
  f.emit('play');
  assert.equal(port.posted.length, 1, 'the same size is not told twice');
  video.videoWidth = 1080; video.videoHeight = 1920;
  f.emit('resize', video);
  assert.deepEqual([...port.posted[1].size], [1080, 1920], 'the next video is upright');
});

test('not zoomed, the shown video is placed by the browser: centred, or a wide one at the top', () => {
  const video = element('video', { width: 1920, height: 1080 });
  video.videoWidth = 1280; video.videoHeight = 720;
  const controls = element('div');
  const box = element('div', { children: [video] });
  const player = element('div', { children: [box, controls] });
  const f = fixture({ full: player });
  const port = f.connections[0];
  port.send({ fill: false });
  assert.equal(video.getAttribute(PLACE), 'centre', 'centred unless the app says otherwise');
  assert.ok(box.hasAttribute(PLACE_PATH) && player.hasAttribute(PLACE_PATH), 'the line it sits in can\'t hold it');
  assert.ok(!controls.hasAttribute(PLACE_PATH) && !video.hasAttribute(PLACE_PATH));
  port.send({ fill: false, top: true });
  assert.equal(video.getAttribute(PLACE), 'top');
  video.videoWidth = 1080; video.videoHeight = 1920;
  f.emit('resize', video);
  assert.equal(video.getAttribute(PLACE), 'centre', 'an upright video stays centred');
  video.videoWidth = 1280; video.videoHeight = 720;
  f.emit('resize', video);
  port.send({ fill: true, top: true });
  assert.ok(!video.hasAttribute(PLACE) && !box.hasAttribute(PLACE_PATH), 'zoomed to fill, it covers the screen instead');
  port.send({ fill: false, pip: true, top: true });
  assert.ok(!video.hasAttribute(PLACE), 'the small window shows it its own way');
  port.send({ fill: false, top: 'yes' });
  assert.equal(video.getAttribute(PLACE), 'centre', 'only true counts');
  f.change(null);
  assert.ok(!video.hasAttribute(PLACE) && !box.hasAttribute(PLACE_PATH), 'and when full screen ends, the page as it was');
});

test('the portrait video box stays opaque across seeks, player changes and a round trip through PiP', () => {
  const css = readFileSync(join(__dirname, '../../main/assets/guard/fill.css'), 'utf8');
  assert.match(css, /@media \(orientation: portrait\)\s*\{\s*video\[data-allowlist-place\]\s*\{[^}]*background:\s*#000 !important;/);
  const first = element('video', { width: 600, height: 400, paused: false });
  const next = element('video', { width: 600, height: 400 });
  for (const v of [first, next]) Object.assign(v, { videoWidth: 640, videoHeight: 360 });
  const f = fixture({ full: element('div', { children: [first, next] }) });
  const port = f.connections[0];
  port.send({ fill: false, top: true });
  f.emit('seeked', first);
  assert.equal(first.getAttribute(PLACE), 'top');
  first.paused = true;
  next.paused = false;
  f.emit('play', next);
  assert.equal(first.hasAttribute(PLACE), false);
  assert.equal(next.getAttribute(PLACE), 'top');
  port.send({ fill: false, top: true, pip: true });
  assert.equal(next.hasAttribute(PLACE), false);
  port.send({ fill: false, top: true });
  assert.equal(next.getAttribute(PLACE), 'top');
  f.change(null);
  assert.equal(next.hasAttribute(PLACE), false);
});

test('the black bars built into a wide picture are told once two frames agree, and only smaller after', () => {
  const video = element('video', { width: 1920, height: 1080, paused: false });
  Object.assign(video, { videoWidth: 1920, videoHeight: 1080, readyState: 4, currentSrc: 'blob:film' });
  let dark = 15; // of 120 rows
  const f = fixture({ full: element('div', { children: [video] }), frame: () => dark });
  const port = f.connections[0];
  const bars = () => port.posted[port.posted.length - 1].bars;
  const share = rows => Math.round((rows + 0.5) / 120 * 1000) / 1000;
  assert.equal(bars(), 0, 'none known on connecting');
  f.tick();
  assert.equal(bars(), 0, 'one frame could be a dark scene');
  f.tick();
  assert.equal(bars(), share(15));
  dark = 30; f.tick();
  assert.equal(bars(), share(15), 'a darker frame doesn\'t make them bigger');
  dark = 10; f.tick();
  assert.equal(bars(), share(10), 'a lighter one shows they were smaller');
  dark = 'black'; f.tick();
  assert.equal(bars(), share(10), 'a black frame says nothing');
  video.currentSrc = 'blob:next';
  dark = 2; f.tick();
  assert.equal(bars(), 0, 'the next picture starts again');
  f.tick();
  assert.equal(bars(), 0, 'too thin to be bars');
  f.change(null);
  assert.ok(port.closed);
});

test('an upright picture, or one that can\'t be read, is never trimmed', () => {
  const upright = element('video', { width: 1080, height: 1920, paused: false });
  Object.assign(upright, { videoWidth: 1080, videoHeight: 1920, readyState: 4, currentSrc: 'blob:short' });
  const f = fixture({ full: element('div', { children: [upright] }), frame: () => 30 });
  f.tick(); f.tick(); f.tick();
  assert.ok(f.connections[0].posted.every(m => m.bars === 0));
  const wide = element('video', { width: 1920, height: 1080, paused: false });
  Object.assign(wide, { videoWidth: 1920, videoHeight: 1080, readyState: 4, currentSrc: 'blob:film' });
  const g = fixture({ full: element('div', { children: [wide] }) }); // no way to copy a frame
  g.tick(); g.tick(); g.tick();
  assert.ok(g.connections[0].posted.every(m => m.bars === 0));
});
