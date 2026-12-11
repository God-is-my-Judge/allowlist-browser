// Every request the engine makes for a page (the page itself, frames, pictures,
// scripts, styles, fetch/XHR, WebSockets, service-worker and redirect hops) passes
// through here before it is sent. The decision is made by the app (Allowlist.kt), so
// there is one set of rules; this script only asks and obeys.
// When in doubt, refuse: no answer, a wrong answer or an error all cancel the request.
'use strict';

// A decision belongs to the exact address and request kind. Parts and frames also depend on
// the page they belong to. Paths and queries can select different permissions on the same host.
const cache = new Map();

// The address of the page showing in the tab: the request itself for a page, else the outermost
// frame's document. Empty when there is none (a background worker): only the general rules apply.
function topOf(details) {
  if (details.type === 'main_frame') return details.url;
  const up = details.frameAncestors;
  if (up && up.length) return up[up.length - 1].url || '';
  return details.documentUrl || '';
}

function key(details, top, kind) {
  const address = details.url.split('#', 1)[0];
  const owner = kind === 'page' ? '' : top.split('#', 1)[0];
  return JSON.stringify([kind, address, owner]);
}

async function ask(details) {
  const top = topOf(details);
  const kind = details.type === 'main_frame' ? 'page' : details.type === 'sub_frame' ? 'frame' : 'part';
  const k = key(details, top, kind);
  if (!details.incognito && cache.has(k)) return cache.get(k);
  try {
    const r = await browser.runtime.sendNativeMessage('allowlist', {
      url: details.url, kind, top, incognito: details.incognito === true
    });
    // Fresh decisions use a string: time can change or a blocked path can share this origin.
    if (typeof r !== 'boolean') return r === 'allow-once';
    if (details.incognito) return r;
    if (cache.size > 500) cache.clear();
    cache.set(k, r);
    return r;
  } catch (e) {
    return false;
  }
}

browser.webRequest.onBeforeRequest.addListener(
  async (details) => ((await ask(details)) ? {} : { cancel: true }),
  { urls: ['<all_urls>'] },
  ['blocking']
);
