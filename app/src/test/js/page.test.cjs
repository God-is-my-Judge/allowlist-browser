const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const { runInNewContext } = require('node:vm');

const script = readFileSync(join(__dirname, '../../main/assets/guard/page.js'), 'utf8');

function fixture(pathname = '/article', failures = 0) {
  const fields = [], timers = [], listeners = {};
  let ask, answer;
  const body = {
    nodeType: 1, tagName: 'BODY', getAttribute: () => null, closest: () => null,
    querySelectorAll: selector => selector.startsWith('video') ? fields : [],
  };
  function connectNative() {
    if (failures-- > 0) throw Error('not ready');
    return {
      onDisconnect: { addListener() {} }, onMessage: { addListener(fn) { ask = fn; } },
      postMessage(value) { answer = value; },
    };
  }
  runInNewContext(script, {
    browser: { runtime: { connectNative } },
    location: { pathname, href: 'https://example.org' + pathname },
    window: { addEventListener() {}, scrollY: 0 }, innerHeight: 720, innerWidth: 360,
    document: { body, addEventListener(name, fn) { listeners[name] = fn; }, querySelectorAll: () => fields },
    Node: { TEXT_NODE: 3, ELEMENT_NODE: 1 },
    getComputedStyle: () => ({ visibility: 'visible', display: 'block', fontSize: '16px', fontStyle: 'normal' }),
    setTimeout(fn) { timers.push(fn); },
  });
  return {
    timers, fields, listeners,
    fill(text) { body.firstChild = { nodeType: 3, parentElement: body, data: text }; },
    ask(what) { answer = undefined; ask({ id: 1, ask: what }); return answer; },
  };
}

test('tab retention gets only an edit flag and request ID, never the form values', () => {
  const page = fixture();
  page.fields.push({ value: 'private text' });
  assert.deepEqual({ ...page.ask('edited') }, { id: 1, edited: false });
  page.listeners.input();
  assert.deepEqual({ ...page.ask('edited') }, { id: 1, edited: true });
});

test('automatic Reader can retry a late connection and a still-empty article', () => {
  const page = fixture('/article', 2);
  page.timers.shift()();
  page.timers.shift()();
  assert.equal(page.ask('automaticReader').pending, true);
  const text = 'We followed a quiet path along the river to the valley. '.repeat(3);
  page.fill(text);
  const article = page.ask('automaticReader');
  assert.equal(article.pending, false);
  assert.equal(article.blocks[0].r[0].t, text.trim());
});

test('previews skip sensitive fields even when they appear after the initial check', () => {
  for (const input of [{ type: 'password' }, { type: 'email' }, { autocomplete: 'cc-number' },
      { autocomplete: 'one-time-code' }, { value: 'private detail' }]) {
    const page = fixture();
    assert.equal(page.ask('preview').allowed, true);
    page.fields.push({
      tagName: 'INPUT', type: 'text', matches: () => false, getClientRects: () => [1],
      getBoundingClientRect: () => ({ top: 10, left: 20, bottom: 40, right: 300 }), ...input,
    });
    const answer = page.ask('preview');
    assert.equal(answer.allowed, false);
    assert.deepEqual(Object.keys(answer).sort(), ['allowed', 'id', 'url']);
  }
});

test('sign-in, payment and user edits rule out automatic Reader and pictures, while manual Reader works', () => {
  for (const path of ['/ap/signin', '/checkout/payment', '/article']) {
    const page = fixture(path);
    page.fill('This article has enough text for the reading view. '.repeat(4));
    if (path === '/article') page.listeners.input();
    assert.equal(page.ask('preview').allowed, false);
    const auto = page.ask('automaticReader');
    assert.equal(auto.blocks.length, 0);
    assert.ok(!auto.pending);
    assert.ok(page.ask('reader').blocks.length);
  }
});
