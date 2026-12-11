const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { join } = require('node:path');
const { runInNewContext } = require('node:vm');

const script = readFileSync(join(__dirname, '../../main/assets/guard/consent.js'), 'utf8');

// The script's decisions, without a page: it hands them over and stops when asked to.
function rules() {
  let api = null;
  runInNewContext(script, { allowlistConsentExport: a => { api = a; } });
  assert.ok(api, 'the script exports its rules');
  return api;
}

test('presses only a refusal, never an acceptance', () => {
  const { refuses } = rules();
  for (const t of ['Reject all', 'Reject', 'Decline', 'Deny', 'Refuse all', 'I disagree', 'Accept necessary only',
                   'Accept only necessary', 'Only necessary cookies', 'Necessary cookies only', 'Strictly necessary only',
                   'Allow essential cookies only', 'Continue without accepting', "Don't accept", 'Do not consent',
                   'No thanks', 'Use necessary cookies only']) {
    assert.equal(refuses(t), true, t);
  }
  for (const t of ['Accept all', 'Accept', 'Allow all', 'Agree', 'I agree', 'Got it', 'OK', 'Accept all cookies',
                   'Allow all cookies', 'Manage preferences', 'Cookie settings', 'Learn more', 'Agree to all',
                   'Accept all or reject', '', 'Reject all — but this label is far too long to be a single button on a notice']) {
    assert.equal(refuses(t), false, t);
  }
});

test('reads a cookie or consent notice, not a page', () => {
  const { readsAsNotice } = rules();
  assert.equal(readsAsNotice('We care about your privacy. Bandcamp uses cookies to make the site work the way you expect.'), true);
  assert.equal(readsAsNotice('We use cookies and similar technologies. By clicking Accept you consent to our use of them.'), true);
  assert.equal(readsAsNotice('Your privacy choices: manage how we use tracking technologies.'), true);
  assert.equal(readsAsNotice('Cookies'), false, 'too short to be a notice');
  assert.equal(readsAsNotice('Subscribe to our newsletter for weekly devotionals and updates.'), false);
  assert.equal(readsAsNotice('Chocolate chip cookies. '.repeat(200)), false, 'too long: a page, such as a recipe');
});

test('the buttons a notice offers are recognised as choices', () => {
  const { CHOICE } = rules();
  for (const t of ['Accept all', 'Reject all', 'Manage options', 'Customise', 'Got it', 'OK', 'Continue', 'Close'])
    assert.match(t, CHOICE, t);
  assert.doesNotMatch('Read the article', CHOICE);
});
