const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const { runInNewContext } = require('node:vm');

const script = readFileSync(join(__dirname, '../../main/assets/guard/quality.js'), 'utf8');

const type = (w, h) => `video/webm; codecs="vp9"; width=${w}; height=${h}; framerate=30`;
const LEVELS = ['hd1080', 'hd720', 'large', 'medium', 'small', 'tiny', 'auto'];

function fixture({ noApp = false } = {}) {
  const asked = [];
  const listeners = new Map();
  const page = {
    Promise,
    MediaSource: { isTypeSupported(t) { asked.push(t); return true; } },
    navigator: { mediaCapabilities: { decodingInfo: async config => ({ supported: true, smooth: true, powerEfficient: true, config }) } },
  };
  const document = { addEventListener(t, fn, capture) { assert.equal(capture, true); listeners.set(t, fn); } };
  const port = { messages: [], closed: false, onMessage: { addListener(fn) { port.send = fn; } }, disconnect() { port.closed = true; } };
  const browser = {
    runtime: {
      connectNative(app) {
        if (noApp) throw new Error('no app');
        assert.equal(app, 'quality');
        return port;
      },
    },
  };
  runInNewContext(script, {
    window: { wrappedJSObject: page }, document, browser,
    exportFunction(fn, target, { defineAs }) { target[defineAs] = fn; },
    cloneInto: value => value,
  });
  // A YouTube player with one video in it.
  function youtube(id, levels = LEVELS) {
    const set = [];
    const api = {
      getVideoData: () => ({ video_id: id }),
      getAvailableQualityLevels: () => levels,
      setPlaybackQualityRange: (a, b) => set.push([a, b]),
    };
    const video = { videoWidth: 0, videoHeight: 0, closest: s => (s === '.html5-video-player' ? { wrappedJSObject: api } : null) };
    return {
      set, video,
      plays(w, h, event = 'resize') { video.videoWidth = w; video.videoHeight = h; listeners.get(event)({ type: event, target: video }); },
    };
  }
  return {
    page, asked, port, youtube,
    answer(m) { port.send(m); },
    supports: (w, h) => page.MediaSource.isTypeSupported(type(w, h)),
  };
}

test('until the app answers, nothing above 360p', () => {
  const f = fixture();
  assert.equal(f.supports(640, 360), true);
  assert.equal(f.supports(854, 480), false);
  assert.equal(f.supports(1920, 1080), false);
  assert.equal(f.page.MediaSource.isTypeSupported('video/webm; codecs="vp9"'), true, 'no size: the browser decides');
  assert.equal(f.asked.length, 2, 'sizes within the limit, and no size, go to the browser');
});

test('the chosen quality applies once the app says, and 0 means no limit', () => {
  const f = fixture();
  f.answer({ cap: 720 });
  assert.ok(f.port.closed, 'one answer is all it needs');
  assert.equal(f.supports(1280, 720), true);
  assert.equal(f.supports(1920, 1080), false);
  const g = fixture();
  g.answer({ cap: 0 });
  assert.equal(g.supports(3840, 2160), true);
  const h = fixture();
  h.answer({ cap: 'high' });
  assert.equal(h.supports(854, 480), false, 'a nonsense answer leaves the default');
});

test('upright and wide videos are named by their quality', () => {
  const f = fixture();
  assert.equal(f.supports(360, 640), true, 'an upright 360p Short');
  assert.equal(f.supports(1080, 1920), false, 'an upright 1080p Short');
  assert.equal(f.supports(854, 356), false, 'a wide film in 480p');
  assert.equal(f.supports(640, 266), true, 'a wide film in 360p');
});

test('media capabilities give the same answer', async () => {
  const f = fixture();
  const big = await f.page.navigator.mediaCapabilities.decodingInfo({ type: 'media-source', video: { width: 1920, height: 1080 } });
  assert.deepEqual({ ...big }, { supported: false, smooth: false, powerEfficient: false });
  const small = await f.page.navigator.mediaCapabilities.decodingInfo({ type: 'media-source', video: { width: 640, height: 360 } });
  assert.equal(small.supported, true);
  const sound = await f.page.navigator.mediaCapabilities.decodingInfo({ type: 'media-source', audio: { contentType: 'audio/mp4' } });
  assert.equal(sound.supported, true);
});

test('a YouTube video playing above the choice is told it once; below, YouTube chooses', () => {
  const f = fixture();
  f.answer({ cap: 240 });
  const yt = f.youtube('a');
  yt.plays(256, 144);
  yt.plays(426, 240);
  assert.deepEqual(yt.set, [], 'at or below the choice, nothing is set');
  yt.plays(1280, 720);
  assert.deepEqual(yt.set, [['small', 'small']]);
  yt.plays(1920, 1080, 'playing');
  assert.deepEqual(yt.set, [['small', 'small']], 'a higher pick from its own menu stands');
  const next = f.youtube('b');
  next.plays(854, 480);
  assert.deepEqual(next.set, [['small', 'small']], 'the next video is told again');
});

test('YouTube gets the closest level it has, and nothing with no limit', () => {
  const f = fixture();
  f.answer({ cap: 480 });
  const few = f.youtube('a', ['hd1080', 'hd720', 'medium', 'auto']);
  few.plays(1920, 1080);
  assert.deepEqual(few.set, [['medium', 'medium']], 'no 480p: the best below it');
  const g = fixture();
  g.answer({ cap: 240 });
  const high = g.youtube('b', ['hd1080', 'hd720', 'auto']);
  high.plays(1280, 720);
  assert.deepEqual(high.set, [['hd720', 'hd720']], 'all above: its lowest');
  const h = fixture();
  h.answer({ cap: 0 });
  const free = h.youtube('c');
  free.plays(3840, 2160);
  assert.deepEqual(free.set, []);
});

test('a video that isn\'t in a YouTube player is left alone', () => {
  const f = fixture();
  const plain = f.youtube('a');
  plain.video.closest = () => null;
  plain.plays(1920, 1080);
  assert.deepEqual(plain.set, []);
});

test('without the app, the default stands and nothing throws', () => {
  const f = fixture({ noApp: true });
  assert.equal(f.supports(854, 480), false);
  assert.equal(f.supports(640, 360), true);
});
