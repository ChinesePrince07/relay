import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { runInNewContext } from 'node:vm';
import { defaultName, errorText, isConfigured, isIos, screenFor } from '../public/app/logic.js';

const ready = {
  configured: true,
  ios: false,
  standalone: false,
  supported: true,
  signedIn: true,
  permission: 'granted',
  registered: true,
};

test('the web app picks one screen from its state', () => {
  assert.equal(screenFor(ready), 'ready');
  assert.equal(screenFor({ ...ready, configured: false }), 'setup');
  assert.equal(screenFor({ ...ready, ios: true }), 'home-screen');
  assert.equal(screenFor({ ...ready, ios: true, standalone: true }), 'ready');
  assert.equal(screenFor({ ...ready, supported: false }), 'unsupported');
  assert.equal(screenFor({ ...ready, signedIn: false }), 'signed-out');
  assert.equal(screenFor({ ...ready, permission: 'default' }), 'notifications');
  assert.equal(screenFor({ ...ready, registered: false }), 'notifications');
});

test('placeholders mean not configured, the filled file is', async () => {
  const blank = { apiKey: '[PLACEHOLDER]', appId: '[PLACEHOLDER]' };
  assert.equal(isConfigured(blank, '[PLACEHOLDER]'), false);
  const { firebaseConfig, vapidKey } = await import('../public/app/firebase-config.js');
  assert.equal(isConfigured(firebaseConfig, vapidKey), true);
  assert.equal(isConfigured({ apiKey: 'a', appId: 'b' }, 'key'), true);
  assert.equal(isConfigured({ apiKey: 'a' }, ''), false);
});

test('iPhones and iPads are recognised, and get a default name', () => {
  const iphone = 'Mozilla/5.0 (iPhone; CPU iPhone OS 19_0 like Mac OS X)';
  assert.equal(isIos(iphone, 'iPhone', 5), true);
  assert.equal(isIos('Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7)', 'MacIntel', 5), true);
  assert.equal(isIos('Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7)', 'MacIntel', 0), false);
  assert.equal(defaultName(iphone, true), 'iPhone');
  assert.equal(defaultName('Mozilla/5.0 (Macintosh)', true), 'iPad');
  assert.equal(defaultName('Mozilla/5.0 (Linux; Android 16)', false), 'Android browser');
  assert.equal(defaultName('curl', false), 'Browser');
});

test('server errors become short lines', () => {
  assert.equal(errorText(401, 'bad_token'), 'Sign in again.');
  assert.match(errorText(409, 'too_many_devices'), /10 devices/);
  assert.equal(errorText(0), 'No connection. Try again.');
});

test('the shared store reads push data and keeps only the newest 50', () => {
  const sandbox = {};
  const code = readFileSync(new URL('../public/app/store.js', import.meta.url), 'utf8');
  runInNewContext(code, { self: sandbox });
  const store = sandbox.RelayStore;
  const payload = {
    data: { sender: 'Bank', body: 'Code 1234', fromName: 'Pixel', sim: '1', time: '1700' },
    notification: { title: 'Bank', body: 'Code 1234' },
  };
  assert.deepEqual({ ...store.textFromPush(payload, 5) }, {
    sender: 'Bank',
    body: 'Code 1234',
    fromName: 'Pixel',
    sim: '1',
    time: 1700,
  });
  const fallback = store.textFromPush({ notification: { title: 'T', body: 'B' } }, 9);
  assert.equal(fallback.sender, 'T');
  assert.equal(fallback.time, 9);
  assert.equal(store.textFromPush(null, 3).sender, 'New text');
  const keys = Array.from({ length: 52 }, (_, i) => i + 1);
  assert.deepEqual([...store.keysToDrop(keys, store.KEEP)], [1, 2]);
  assert.deepEqual([...store.keysToDrop([1, 2], store.KEEP)], []);
});
