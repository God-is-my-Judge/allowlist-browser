const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { runInNewContext } = require('node:vm');
const { join } = require('node:path');

const source = readFileSync(join(__dirname, '../../main/assets/guard/guard.js'), 'utf8');
const page = 'https://example.org/';
const part = (url) => ({ url, type: 'fetch', documentUrl: page });

function makeGuard(answer) {
  let listener;
  const requests = [];
  const browser = {
    runtime: {
      sendNativeMessage: async (channel, request) => {
        assert.equal(channel, 'allowlist');
        requests.push(request);
        return answer(request);
      },
    },
    webRequest: { onBeforeRequest: { addListener: (callback) => { listener = callback; } } },
  };
  runInNewContext(source, { browser });
  return { permits: async (details) => (await listener(details)).cancel !== true, requests };
}

test('schedule decisions are read again for the same address when its window closes or opens', async () => {
  let allowed = true;
  const guard = makeGuard(() => allowed ? 'allow-once' : 'deny-once');
  const details = { url: page, type: 'main_frame' };
  assert.equal(await guard.permits(details), true);
  allowed = false;
  assert.equal(await guard.permits(details), false);
  allowed = true;
  assert.equal(await guard.permits(details), true);
  assert.equal(guard.requests.length, 3);
});

test('a blocked path stays blocked when a part from the same origin was allowed', async () => {
  const guard = makeGuard(({ url }) => url.endsWith('/blocked') ? 'deny-once' : 'allow-once');
  assert.equal(await guard.permits(part(page + 'script')), true);
  assert.equal(await guard.permits(part(page + 'blocked')), false);
  assert.equal(guard.requests.length, 2);
});

test('a static answer can be cached, while an error or invalid answer fails closed and can retry', async () => {
  let count = 0;
  const guard = makeGuard(() => {
    count += 1;
    if (count === 1) throw new Error('message failed');
    if (count === 2) return { allowed: true };
    return true;
  });
  assert.equal(await guard.permits(part(page + 'script')), false);
  assert.equal(await guard.permits(part(page + 'script')), false);
  assert.equal(await guard.permits(part(page + 'script')), true);
  assert.equal(await guard.permits(part(page + 'script')), true);
  assert.equal(guard.requests.length, 3);
});

test('cached parts distinguish paths, queries, and owning pages', async () => {
  const css = 'https://assets.example/theme.css?edition=one';
  const guard = makeGuard(request => request.url === css && request.top === page);
  assert.equal(await guard.permits(part(css)), true);
  assert.equal(await guard.permits(part('https://assets.example/cover.css')), false);
  assert.equal(await guard.permits(part('https://assets.example/theme.css?edition=two')), false);
  assert.equal(await guard.permits({ ...part(css), documentUrl: 'https://second.example/' }), false);
  assert.equal(await guard.permits(part(css)), true);
  assert.equal(guard.requests.length, 4);
});

test('private requests use the current policy and leave no decision for ordinary tabs', async () => {
  let allowed = true;
  const guard = makeGuard(() => allowed);
  const ordinary = part('https://example.org/file');
  const privateRequest = { ...ordinary, incognito: true };
  assert.equal(await guard.permits(privateRequest), true);
  allowed = false;
  assert.equal(await guard.permits(ordinary), false);
  allowed = true;
  assert.equal(await guard.permits(privateRequest), true);
  assert.deepEqual(guard.requests.map(request => request.incognito), [true, false, true]);
});
