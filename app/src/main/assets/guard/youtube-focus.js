// Enabled only by the PIN-protected Site rules switch. Mark the current route too:
// YouTube reuses its document for search, subscriptions, channels and playback.
'use strict';
(() => {
  function route() {
    const path = location.pathname.replace(/\/+$/, '') || '/';
    const page = path === '/' ? 'home' : path === '/watch' ? 'watch' : 'other';
    if (document.documentElement.getAttribute('data-allowlist-youtube') !== page)
      document.documentElement.setAttribute('data-allowlist-youtube', page);
  }
  function enable() {
    if (!document.documentElement) {
      document.addEventListener('DOMContentLoaded', enable, { once: true });
      return;
    }
    route();
    for (const type of ['yt-navigate-start', 'yt-navigate-finish', 'yt-page-data-updated', 'popstate', 'pageshow'])
      window.addEventListener(type, route, true);
    // Some mobile transitions emit none of the desktop events.
    let previous = location.pathname;
    new MutationObserver(() => {
      if (previous !== location.pathname) { previous = location.pathname; route(); }
    }).observe(document.documentElement, { childList: true, subtree: true });
  }
  browser.runtime.sendNativeMessage('youtubeFocus', {}).then(on => { if (on === true) enable(); }).catch(() => {});
})();
