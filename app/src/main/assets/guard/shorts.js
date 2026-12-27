// On Back from a creator, mobile YouTube sometimes rebuilds a multi-Short carousel with just
// the current video. Touches still arrive, but there is nothing on either side to swipe to.
// Keep only the adjacent video IDs the player had already displayed in its thumbnail strip.
// The usual YouTube gestures, browser history and request checks stay in charge everywhere else.
(() => {
  'use strict';
  const item = '#carousel-items > .carousel-item';
  const active = item + '[aria-hidden="false"]';
  const passive = { capture: true, passive: true };
  let visit = null;
  let restored = false;
  let start = null;

  function current() {
    return /^\/shorts\/([\w-]{11})\/?$/.exec(location.pathname)?.[1];
  }

  function thumbnail(el) {
    // Only an ID can become a destination. Never open a URL supplied by an image.
    const image = el?.style.backgroundImage || '';
    return /^url\(["']?https:\/\/i\d*\.ytimg\.com\/vi(?:_webp)?\/([\w-]{11})\//.exec(image)?.[1];
  }

  // YouTube changes the address without loading a new document. Capture the neighbors before
  // the channel name or avatar removes the carousel. No data is written to storage.
  window.addEventListener('click', e => {
    if (!e.isTrusted || !e.target.closest?.('yt-reel-channel-bar-view-model')) return;
    const id = current();
    if (!id) return;
    const slide = document.querySelector(active);
    if (thumbnail(slide) !== id) return;
    const before = thumbnail(slide.previousElementSibling);
    const after = thumbnail(slide.nextElementSibling);
    if (before || after) visit = { id, before, after };
    else if (visit?.id !== id) visit = null;
    restored = false;
  }, passive);

  window.addEventListener('popstate', e => {
    if (!e.isTrusted) return;
    start = null;
    restored = !!visit && visit.id === current();
  }, passive);

  function stuck() {
    if (!restored || current() !== visit.id || document.hidden) return false;
    const slides = document.querySelectorAll(item);
    if (slides.length > 1) restored = false; // YouTube restored the feed itself.
    return slides.length === 1 && thumbnail(slides[0]) === visit.id;
  }

  window.addEventListener('touchstart', e => {
    start = null;
    if (!e.isTrusted || e.touches.length !== 1 || !stuck() ||
        !e.target.closest?.('shorts-video') ||
        e.target.closest('button, a, input, textarea, [role="button"], [role="dialog"]')) return;
    start = e.touches[0];
  }, passive);
  window.addEventListener('touchcancel', () => { start = null; }, passive);
  window.addEventListener('touchend', e => {
    const from = start;
    start = null;
    if (!from || !e.isTrusted || e.touches.length || e.changedTouches.length !== 1) return;
    const to = e.changedTouches[0];
    const dy = to.clientY - from.clientY;
    if (to.identifier !== from.identifier || Math.abs(dy) < 60 ||
        Math.abs(dy) < 1.5 * Math.abs(to.clientX - from.clientX) || !stuck()) return;
    const id = dy < 0 ? visit.after : visit.before;
    if (!id || id === visit.id) return;
    // Like a working Shorts swipe, stay in this tab and replace the current history entry.
    restored = false;
    location.replace(location.origin + '/shorts/' + id);
  }, passive);
})();
