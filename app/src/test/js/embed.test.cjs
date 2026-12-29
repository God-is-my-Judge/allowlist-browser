const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const { runInNewContext } = require('node:vm');

const source = readFileSync(join(__dirname, '../../main/assets/guard/embed.js'), 'utf8');

function target() {
  const listeners = new Map();
  return {
    addEventListener(type, fn) { listeners.set(type, [...(listeners.get(type) || []), fn]); },
    fire(type, event = {}) { for (const fn of listeners.get(type) || []) fn(event); },
  };
}

function frame({ top = false, players = [] } = {}) {
  const ports = [];
  let now = 1000;
  let timers = [];
  const window = target();
  window.top = top ? window : {};
  const document = target();
  document.querySelectorAll = () => players;
  const location = { href: 'https://www.youtube.com/embed/abc', replace(url) { location.href = url; } };
  const browser = { runtime: { connectNative(name) {
    const port = {
      name, sent: [], closed: false,
      postMessage(m) { port.sent.push(JSON.parse(JSON.stringify(m))); },
      disconnect() { port.closed = true; },
      onMessage: { addListener(fn) { port.receive = fn; } },
      onDisconnect: { addListener(fn) { port.gone = fn; } },
    };
    ports.push(port);
    return port;
  } } };
  runInNewContext(source, {
    window, document, location, browser, JSON, Set,
    Date: { now: () => now },
    setTimeout(fn, ms) { const t = { fn, at: now + ms }; timers.push(t); return t; },
    clearTimeout(t) { timers = timers.filter(x => x !== t); },
  });
  return {
    ports, window, document, location,
    get last() { const p = ports.at(-1); const { url, ...state } = p.sent.at(-1); return state; },
    pass(ms) {
      const end = now + ms;
      for (;;) {
        const next = timers.filter(t => t.at <= end).sort((a, b) => a.at - b.at)[0];
        if (!next) break;
        now = next.at;
        timers = timers.filter(t => t !== next);
        next.fn();
      }
      now = end;
    },
    get waiting() { return timers.length; },
  };
}

const player = () => ({ paused: true, ended: false, isConnected: true, pause() { this.paused = true; } });
const idle = { playing: false, used: false, touched: false };

test('the outer page never connects, and an inner one starts out idle', () => {
  assert.equal(frame({ top: true }).ports.length, 0);
  const f = frame();
  assert.equal(f.ports[0].name, 'embed');
  assert.deepEqual(f.last, idle);
  assert.equal(f.ports[0].sent[0].url, 'https://www.youtube.com/embed/abc');
  assert.equal(f.waiting, 0, 'nothing runs in a page that just sits there');
});

test('playing is told once, until it pauses, ends or is taken out', () => {
  const video = player();
  const f = frame({ players: [video] });
  video.paused = false;
  f.document.fire('play', { target: video });
  f.document.fire('playing', { target: video });
  assert.equal(f.last.playing, true);
  assert.equal(f.ports[0].sent.length, 2);
  f.pass(120000);
  assert.equal(f.ports[0].sent.length, 2);
  video.paused = true;
  f.document.fire('pause', { target: video });
  assert.equal(f.last.playing, false);
  video.paused = false;
  f.document.fire('playing', { target: video });
  video.isConnected = false;               // no event reaches the page
  f.pass(5000);
  assert.equal(f.last.playing, false);
  assert.equal(f.waiting, 0);
  video.isConnected = true;
  f.document.fire('play', { target: video });
  assert.equal(f.last.playing, true);
  video.error = {};                        // it can't be played, though it isn't paused
  f.document.fire('error', { target: video });
  assert.equal(f.last.playing, false);
});

test('a touch counts for a minute after the last one, and only a real one', () => {
  const f = frame();
  f.window.fire('pointerdown', { isTrusted: false });
  assert.deepEqual(f.last, idle);
  f.window.fire('pointerdown', { isTrusted: true });
  assert.deepEqual(f.last, { playing: false, used: true, touched: true });
  f.pass(40000);
  f.window.fire('wheel', { isTrusted: true });
  f.pass(40000);
  assert.equal(f.last.used, true);
  f.pass(20000);
  assert.deepEqual(f.last, { playing: false, used: false, touched: true });
  f.window.fire('keydown', { isTrusted: true });
  assert.equal(f.last.used, true);
});

test('told to close, it stops what plays and leaves', () => {
  const video = player();
  video.paused = false;
  const f = frame({ players: [video] });
  assert.equal(f.last.playing, true, 'already playing when the script arrived');
  f.ports[0].receive({ other: 1 });
  assert.equal(video.paused, false);
  f.ports[0].receive({ close: true });
  assert.equal(video.paused, true);
  assert.equal(f.location.href, 'about:blank');
});

test('without a schedule the app hangs up and nothing keeps running', () => {
  const video = player();
  const f = frame({ players: [video] });
  f.ports[0].gone();
  video.paused = false;
  f.document.fire('playing', { target: video });
  f.window.fire('pointerdown', { isTrusted: true });
  assert.equal(f.ports[0].sent.length, 1);
  assert.equal(f.waiting, 0);
});

test('brought back from memory by Back, it reports again', () => {
  const f = frame();
  f.window.fire('pagehide', { persisted: true });
  assert.equal(f.ports[0].closed, true);
  f.window.fire('pageshow', { persisted: false });
  assert.equal(f.ports.length, 1);
  f.window.fire('pageshow', { persisted: true });
  assert.equal(f.ports.length, 2);
  assert.deepEqual(f.last, idle);
});
