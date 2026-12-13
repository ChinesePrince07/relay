import assert from 'node:assert/strict';
import { test } from 'node:test';
import { BODY_LIMIT, clientIp, devicesDeps, handler, liveDeps } from '../lib/http.js';
import { resend, upstash } from '../lib/services.js';
import { fakeDeps } from './fakes.js';

function post(body, headers = {}) {
  return new Request('https://relay.test/api/x', { method: 'POST', body, headers });
}

test('handler turns logic results into JSON responses', async () => {
  const fake = fakeDeps();
  const logic = async (deps, input) => ({ status: 201, body: { got: input.a } });
  const echo = handler(logic, () => fake.deps);
  const response = await echo(post('{"a":1}'));
  assert.equal(response.status, 201);
  assert.deepEqual(await response.json(), { got: 1 });
});

test('handler rejects bodies over 16 KB and non-objects', async () => {
  const fake = fakeDeps();
  const route = handler(async () => ({ status: 200, body: {} }), () => fake.deps);
  const big = JSON.stringify({ a: 'x'.repeat(BODY_LIMIT) });
  assert.equal((await route(post(big))).status, 413);
  assert.equal((await route(post('[1]'))).status, 400);
  assert.equal((await route(post('not json'))).status, 400);
});

test('handler hides internal errors', async () => {
  const route = handler(async () => {
    throw new Error('kv down with secret details');
  }, () => fakeDeps().deps);
  const response = await route(post('{}'));
  assert.equal(response.status, 500);
  assert.deepEqual(await response.json(), { error: 'server_error' });
});

test('clientIp takes the first forwarded address', () => {
  assert.equal(clientIp(post('{}', { 'x-forwarded-for': '1.1.1.1, 2.2.2.2' })), '1.1.1.1');
  assert.equal(clientIp(post('{}', { 'x-real-ip': '3.3.3.3' })), '3.3.3.3');
});

test('liveDeps refuses a short secret', () => {
  assert.throws(() => liveDeps({ RELAY_SECRET: 'short' }));
});

test('devicesDeps needs all three Firebase variables', () => {
  assert.throws(() => devicesDeps({ FIREBASE_PROJECT_ID: 'p', FIREBASE_CLIENT_EMAIL: 'e' }));
  const env = { FIREBASE_PROJECT_ID: 'p', FIREBASE_CLIENT_EMAIL: 'e', FIREBASE_PRIVATE_KEY: 'k' };
  const deps = devicesDeps(env);
  assert.equal(typeof deps.verify, 'function');
  assert.equal(typeof deps.push.send, 'function');
});

test('upstash sends commands as JSON arrays with the bearer token', async () => {
  const calls = [];
  const fetchFn = async (url, init) => {
    calls.push({ url, init });
    return Response.json({ result: calls.length === 2 ? 1 : 'OK' });
  };
  const kv = upstash('https://kv.test', 'tok', fetchFn);
  await kv.set('k', 'v', 600);
  assert.equal(await kv.sismember('s', 'm'), true);
  assert.equal(calls[0].url, 'https://kv.test');
  assert.equal(calls[0].init.headers.Authorization, 'Bearer tok');
  assert.deepEqual(JSON.parse(calls[0].init.body), ['SET', 'k', 'v', 'EX', 600]);
  assert.deepEqual(JSON.parse(calls[1].init.body), ['SISMEMBER', 's', 'm']);
});

test('upstash throws on an error reply', async () => {
  const kv = upstash('https://kv.test', 'tok', async () => Response.json({ error: 'ERR' }));
  await assert.rejects(kv.get('k'));
});

test('resend posts a plain-text email', async () => {
  let seen;
  const fetchFn = async (url, init) => {
    seen = { url, init };
    return Response.json({ id: '1' });
  };
  await resend('re_key', 'Relay <r@x.co>', fetchFn).send({ to: 'a@b.co', subject: 's', text: 't' });
  assert.equal(seen.url, 'https://api.resend.com/emails');
  assert.equal(seen.init.headers.Authorization, 'Bearer re_key');
  const body = JSON.parse(seen.init.body);
  assert.deepEqual(body, { from: 'Relay <r@x.co>', to: ['a@b.co'], subject: 's', text: 't' });
  const failing = resend('k', 'f', async () => new Response('no', { status: 422 }));
  await assert.rejects(failing.send({ to: 'a@b.co', subject: 's', text: 't' }));
});
