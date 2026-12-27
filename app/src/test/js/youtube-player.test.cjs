const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const { runInNewContext } = require('node:vm');

const script = readFileSync(join(__dirname, '../../main/assets/guard/youtube-player.js'), 'utf8');
const placement = runInNewContext(script + '\nyoutubePlacement');

test('wide portrait layout uses the actual bottom of either picture, clearing captions and controls', () => {
  const top = placement(416, 870, 16 / 9, 'top', 44);
  const centre = placement(416, 870, 16 / 9, 'centre', 44);
  assert.equal(top.caption, 238);
  assert.equal(centre.caption, 556);
  assert.ok(top.bar >= top.caption + 44);
  assert.ok(centre.bar >= centre.caption + 44);
  assert.equal(placement(416, 870, 16 / 9, 'top', 0).bar, top.bar);
  const short = placement(416, 680, 16 / 9, 'top', 70);
  assert.ok(short.middle - 28 > short.bar + 88);
  assert.equal(placement(416, 520, 16 / 9, 'centre', 44).bar, null);
  assert.equal(placement(416, 520, 16 / 9, 'centre', 144), null);
});

function fixture() {
  let change, frame;
  class Observer {
    constructor(callback) { change = callback; }
    observe() {}
    unobserve() {}
    disconnect() {}
  }
  function element() {
    const attributes = new Map();
    const properties = new Map();
    return {
      style: {
        getPropertyValue: name => properties.get(name) || '',
        setProperty: (name, value) => properties.set(name, value),
        removeProperty: name => properties.delete(name),
      },
      setAttribute: (k, v) => attributes.set(k, v),
      getAttribute: k => attributes.get(k),
      removeAttribute: k => attributes.delete(k),
      classList: { contains: () => false },
      addEventListener(type, fn) { this['on' + type] = fn; },
      removeEventListener(type) { delete this['on' + type]; },
      appendChild() {},
      remove() { this.removed = true; },
      after(button) { this.button = button; },
      contains: button => !button.removed,
    };
  }
  const video = Object.assign(element(), {
    videoWidth: 1280, videoHeight: 720, duration: 90, currentTime: 30, paused: true,
  });
  const previous = { ...element(), compareDocumentPosition: () => 4 };
  const next = { ...element(), compareDocumentPosition: () => 2 };
  previous.setAttribute('aria-disabled', 'true');
  const row = { ...element(), querySelector: () => element(), querySelectorAll: () => [previous, next] };
  const caption = { ...element(), getBoundingClientRect: () => ({ height: 44 }) };
  const root = {
    ...element(), matches: () => false, getBoundingClientRect: () => ({ width: 416, height: 870 }),
    querySelector(selector) {
      if (selector === '.player-controls-middle-core-buttons') return row;
      if (selector === '.ytp-caption-window-container') {
        return { querySelectorAll: () => [caption], getBoundingClientRect: () => ({ top: 0 }) };
      }
      return this.ad && selector.includes('.ad-showing');
    },
  };
  const document = { fullscreenElement: root, createElement: element, createElementNS: element };
  const player = runInNewContext(script + '\nyoutubePlayer()', {
    document, MutationObserver: Observer, ResizeObserver: Observer,
    Node: { DOCUMENT_POSITION_FOLLOWING: 4 },
    requestAnimationFrame(fn) { frame = fn; return 1; },
    cancelAnimationFrame() { frame = null; },
  });
  function update(place = 'top', back = -15, forward = 0) {
    player.update(place === 'pip' ? null : video, place, back, forward);
    frame?.();
  }
  function click(original) {
    original.button.onclick({ isTrusted: true, preventDefault() {}, stopPropagation() {} });
  }
  return { update, video, root, previous, next, caption, click, refresh() { change(); frame(); } };
}

test('default Back replaces a disabled track, Next stays native until no longer offered', () => {
  const { update, video, previous, next, refresh, click } = fixture();
  update();
  assert.equal(previous.button.getAttribute('aria-label'), 'Back 15 seconds');
  assert.equal(next.button, undefined);
  click(previous);
  assert.equal(video.currentTime, 15);
  next.disabled = true;
  refresh();
  assert.equal(next.button.getAttribute('aria-label'), 'Forward 30 seconds');
  click(next);
  assert.equal(video.currentTime, 45);
  previous.setAttribute('aria-disabled', 'false');
  update('top', 0, 0);
  assert.ok(previous.button.removed);
  assert.equal(previous.getAttribute('data-allowlist-track'), undefined);
  assert.equal(video.paused, true);
});

test('intervals work in fill, clamp at the ends and leave the original player intact in PiP', () => {
  const { update, root, video, previous, next, caption, click } = fixture();
  update('centre', -30, 15);
  assert.equal(caption.style.getPropertyValue('--allowlist-caption-top'), '556px');
  assert.equal(root.style.getPropertyValue('--allowlist-time-top'), '620px');
  update('', -30, 15);
  assert.equal(caption.style.getPropertyValue('--allowlist-caption-top'), '');
  assert.equal(root.style.getPropertyValue('--allowlist-time-top'), '');
  click(previous);
  click(previous);
  assert.equal(video.currentTime, 0);
  click(next);
  assert.equal(video.currentTime, 15);
  video.currentTime = 85;
  click(next);
  assert.equal(video.currentTime, 90);
  update('pip');
  assert.ok(previous.button.removed && next.button.removed);
  assert.equal(next.getAttribute('data-allowlist-track'), undefined);
  update('top', -30, 15);
  assert.equal(caption.style.getPropertyValue('--allowlist-caption-top'), '238px');
  assert.equal(next.button.removed, undefined);
});

test('live timelines and ads keep the native controls', () => {
  const { update, video, root, previous, refresh, click } = fixture();
  video.duration = Infinity;
  update();
  assert.equal(previous.button, undefined);
  video.duration = 90;
  refresh();
  root.ad = true;
  click(previous);
  assert.equal(video.currentTime, 30);
  refresh();
  assert.ok(previous.button.removed);
  assert.equal(root.style.getPropertyValue('--allowlist-time-top'), '');
});
