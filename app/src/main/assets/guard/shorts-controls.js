// Shorts play in the page. Leave YouTube's gestures, caption layer and actual fullscreen alone.
(() => {
  'use strict';
  const attribute = 'data-allowlist-quiet-short';
  const short = () => /^\/shorts\/(?:[\w-]{11}\/?)?$/.test(location.pathname);
  let player = null;
  let timer = null;
  let hidden = false;
  let touching = false;
  // A link can remove the carousel without a final media or navigation event.
  const changes = new MutationObserver(() => {
    if (!short() || !player?.isConnected) reveal();
  });

  function controls(hide) {
    if (hide === hidden) return;
    hidden = hide;
    if (hide) changes.observe(document.documentElement, { childList: true, subtree: true });
    else changes.disconnect();
    document.documentElement.toggleAttribute(attribute, hide);
    browser.runtime.sendNativeMessage('shortsControls', { hidden }).catch(() => {});
  }

  function reveal() {
    clearTimeout(timer);
    timer = null;
    controls(false);
  }

  function playing() {
    return short() && !document.hidden && !document.fullscreenElement &&
      player?.isConnected && !player.paused && !player.ended &&
      player.closest('shorts-video, #shorts-player') &&
      !player.closest('.ad-showing');
  }

  function arm() {
    if (hidden || timer !== null || touching || !playing()) return;
    timer = setTimeout(() => {
      timer = null;
      if (playing() && player.getClientRects().length &&
          !document.activeElement?.closest('input, textarea, [contenteditable="true"]') &&
          ![...document.querySelectorAll('dialog[open], [role="dialog"]:not([aria-hidden="true"])')]
            .some(el => el.getClientRects().length))
        controls(true);
    }, 2500);
  }

  // Mobile YouTube frequently moves the same player between routes without a page load.
  function media(e) {
    if (e.target.localName !== 'video') return;
    if (!short() && !player) return;
    if (short() && e.target.closest('shorts-video, #shorts-player') && !e.target.paused)
      player = e.target;
    if (e.target !== player) return;
    if (!playing()) reveal();
    else arm();
  }
  for (const type of ['playing', 'timeupdate', 'pause', 'ended', 'emptied'])
    window.addEventListener(type, media, true);
  for (const type of ['visibilitychange', 'fullscreenchange', 'pagehide', 'popstate', 'yt-navigate-start'])
    window.addEventListener(type, () => {
      touching = false;
      reveal();
      player = null;
    }, true);

  // Don't intercept a swipe, long press or normal play/pause. A tap brings both bars back.
  const passive = { capture: true, passive: true };
  window.addEventListener('pointerdown', () => {
    if (!player) return;
    touching = true;
    clearTimeout(timer);
    timer = null;
  }, passive);
  for (const type of ['pointerup', 'pointercancel'])
    window.addEventListener(type, () => { touching = false; arm(); }, passive);
  for (const type of ['click', 'keydown', 'focusin'])
    window.addEventListener(type, e => {
      if (!e.isTrusted || !player) return;
      reveal();
      arm();
    }, passive);
})();
