// Built into the Allowlist Browser. Video quality: a video player that asks the browser which
// sizes of video it can play hears "none larger than" the quality chosen in Settings & More ›
// Browser › Video quality, so it picks the best it has at or below that. YouTube's player asks but
// chooses for itself, so a YouTube video that plays larger is told the choice directly (below).
// The script asks the app for the choice as the page starts. It looks only at the size of a video
// playing and, on YouTube, at its player's quality levels; it sends nothing.
'use strict';

(() => {
  const DEFAULT = 360;          // until the app answers, which is before a player usually asks
  let cap = DEFAULT;
  try {
    // The app answers as soon as the page connects; one answer is all it needs.
    const port = browser.runtime.connectNative('quality');
    port.onMessage.addListener(m => {
      if (m && Number.isInteger(m.cap) && m.cap >= 0) cap = m.cap;
      port.disconnect();
    });
  } catch (e) { /* no app: the default stands */ }

  // A size's quality as sites name it: 1920×1080 and an upright 1080×1920 are both 1080p, and so
  // is a wide 1920×800 film, whose width is a 1080p picture's.
  function quality(width, height) {
    const w = Number(width);
    const h = Number(height);
    if (!(w > 0) || !(h > 0)) return 0;
    return Math.round(Math.max(Math.min(w, h), Math.max(w, h) * 9 / 16));
  }

  function tooBig(width, height) { return cap > 0 && quality(width, height) > cap; }

  // 'video/webm; codecs="vp9"; width=1920; height=1080; framerate=30' → its width and height.
  function sizeIn(type) {
    const w = /(?:^|;)\s*width\s*=\s*"?(\d+)/i.exec(type);
    const h = /(?:^|;)\s*height\s*=\s*"?(\d+)/i.exec(type);
    return w && h ? [w[1], h[1]] : null;
  }

  // YouTube's player asks, then chooses for itself. So when a video it plays turns out larger than
  // the choice, it's told directly, once for that video: the best of its levels at or below the
  // choice, or its lowest if all are above. Below the choice it keeps choosing on its own (lower on
  // a slow connection), and a higher pick from its own quality menu stands for that video.
  const LEVELS = { tiny: 144, small: 240, medium: 360, large: 480, hd720: 720, hd1080: 1080, hd1440: 1440, hd2160: 2160, highres: 4320 };
  function level(available) {
    const known = available.filter(l => l in LEVELS).sort((a, b) => LEVELS[b] - LEVELS[a]);
    return known.find(l => LEVELS[l] <= cap) || known[known.length - 1] || null;
  }
  const limited = new Set();
  function limit(e) {
    const video = e.target;
    if (!(cap > 0) || !video || !(video.videoHeight > 0) || quality(video.videoWidth, video.videoHeight) <= cap) return;
    const player = typeof video.closest === 'function' ? video.closest('.html5-video-player') : null;
    const api = player && player.wrappedJSObject;
    if (!api || typeof api.setPlaybackQualityRange !== 'function') return;
    try {
      const id = String(api.getVideoData().video_id || '');
      if (!id || limited.has(id)) return;
      const choice = level(Array.from(api.getAvailableQualityLevels() || [], String));
      if (!choice) return;
      limited.add(id);
      api.setPlaybackQualityRange(choice, choice);
    } catch (err) { /* not YouTube's player after all */ }
  }
  document.addEventListener('resize', limit, true);     // a video's picture size changed
  document.addEventListener('playing', limit, true);

  const page = window.wrappedJSObject;
  if (!page || typeof exportFunction !== 'function') return;

  const source = page.MediaSource;
  if (source && typeof source.isTypeSupported === 'function') {
    const original = source.isTypeSupported;
    exportFunction(function isTypeSupported(type) {
      const size = sizeIn(String(type));
      if (size && tooBig(size[0], size[1])) return false;
      return original.call(source, type);
    }, source, { defineAs: 'isTypeSupported' });
  }

  const capabilities = page.navigator && page.navigator.mediaCapabilities;
  if (capabilities && typeof capabilities.decodingInfo === 'function') {
    const original = capabilities.decodingInfo;
    exportFunction(function decodingInfo(config) {
      const video = config && config.video;
      if (video && tooBig(video.width, video.height)) {
        return page.Promise.resolve(cloneInto({ supported: false, smooth: false, powerEfficient: false }, page));
      }
      return original.call(capabilities, config);
    }, capabilities, { defineAs: 'decodingInfo' });
  }
})();
