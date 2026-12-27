// YouTube creates new cue elements and writes fresh inline sizes when its player resizes.
// Keep one size on the document, independent of the full-screen controls and PiP lifecycle.
'use strict';
(() => {
  function connect() {
    const port = browser.runtime.connectNative('youtubeCaptions');
    port.onMessage.addListener(message => {
      const size = message?.size;
      if (Number.isInteger(size) && size > 0 && size <= 64) {
        document.documentElement.style.setProperty('--allowlist-caption-size', size + 'px');
      }
    });
  }
  if (document.documentElement) connect();
  else document.addEventListener('DOMContentLoaded', connect, { once: true });
})();
