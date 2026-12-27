const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const { runInNewContext } = require('node:vm');

const guard = name => readFileSync(join(__dirname, '../../main/assets/guard', name), 'utf8');
const script = guard('shorts.js');

function fixture() {
  const listeners = new Map();
  const visits = [];
  const location = { origin: 'https://m.youtube.com', pathname: '/shorts/current__01', replace: path => visits.push(path) };
  const slide = id => ({ style: { backgroundImage: 'url("https://i.ytimg.com/vi/' + id + '/frame0.jpg")' } });
  const before = slide('previous_01');
  const showing = slide('current__01');
  const after = slide('next_____01');
  const feed = [before, showing, after];
  let slides = feed;
  const document = {
    querySelector: () => slides.length > 1
      ? { ...showing, previousElementSibling: before, nextElementSibling: after } : showing,
    querySelectorAll: () => slides,
  };
  const window = {
    addEventListener(type, fn, options) {
      assert.ok(options.passive && options.capture);
      listeners.set(type, fn);
    },
  };
  runInNewContext(script, { document, window, location });
  const target = { closest: selector => ['yt-reel-channel-bar-view-model', 'shorts-video'].includes(selector) };
  const point = (x, y) => ({ identifier: 1, clientX: x, clientY: y });
  const emit = (name, e) => listeners.get(name)({ isTrusted: true, target, ...e });
  const start = e => emit('touchstart', { touches: [point(150, 350)], ...e });
  const end = (dy, dx = 0) => emit('touchend', { touches: [], changedTouches: [point(150 + dx, 350 + dy)] });
  return {
    before, after, showing, document, location, visits, emit, start, end,
    swipe(dy, dx, e) { start(e); end(dy, dx); },
    visitCreator() { emit('click'); location.pathname = '/@creator/shorts'; slides = []; },
    back(healthy = false) {
      location.pathname = '/shorts/current__01';
      emit('popstate');
      slides = healthy ? feed : [showing];
    },
    recover() { slides = feed; },
  };
}

test('the fix only runs on top-level YouTube documents, including same-document navigation to Shorts', () => {
  const entry = JSON.parse(guard('manifest.json')).content_scripts.find(s => s.js?.includes('shorts.js'));
  assert.deepEqual(entry.matches, ['https://m.youtube.com/*', 'https://www.youtube.com/*']);
  assert.equal(entry.all_frames, false);
});

test('after the feed collapses on Back, either swipe opens the original neighbor exactly once', () => {
  for (const [delta, expected] of [[-160, 'next_____01'], [160, 'previous_01']]) {
    const f = fixture();
    f.visitCreator();
    f.back();
    f.swipe(delta);
    f.swipe(delta);
    assert.deepEqual(f.visits, ['https://m.youtube.com/shorts/' + expected]);
  }
});

test('ordinary playback, a different Short and a feed that repairs itself keep their own gestures', () => {
  const f = fixture();
  f.back();
  f.swipe(-160);
  const g = fixture();
  g.visitCreator();
  g.back(true);
  g.swipe(160);
  g.back();
  g.start();
  g.recover();
  g.end(-160);
  g.back();
  g.location.pathname = '/shorts/different01';
  g.swipe(-160);
  assert.deepEqual([...f.visits, ...g.visits], []);
});

test('taps, sideways swipes, touches on controls, cancellation, pinches and synthetic touches stay alone', () => {
  const f = fixture();
  f.visitCreator();
  f.back();
  f.swipe(20);
  f.swipe(90, 150);
  f.swipe(180, 0, { target: { closest: () => true } });
  f.start();
  f.emit('touchcancel');
  f.end(-160);
  f.start();
  f.start({ touches: [{}, {}] });
  f.end(-160);
  f.swipe(150, 0, { isTrusted: false });
  assert.deepEqual(f.visits, []);
});

test('never use arbitrary image addresses or a different restored player as navigation targets', () => {
  const f = fixture();
  f.before.style.backgroundImage = 'url("https://images.example/vi/previous_01/frame.jpg")';
  f.visitCreator();
  f.back();
  f.swipe(160);
  f.showing.style.backgroundImage = f.after.style.backgroundImage;
  f.swipe(-160);
  assert.deepEqual(f.visits, []);
});
