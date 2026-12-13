import assert from 'node:assert/strict';
import { createSign, generateKeyPairSync, verify } from 'node:crypto';
import { test } from 'node:test';
import {
  FCM_SCOPE,
  KEYS_URL,
  TOKEN_URL,
  accessTokens,
  fcm,
  keyStore,
  maxAge,
  serviceJwt,
  verifyIdToken,
} from '../lib/firebase.js';

const PROJECT = 'relay-test';
const NOW = Date.UTC(2026, 0, 1, 12);
const SECONDS = Math.floor(NOW / 1000);

const google = generateKeyPairSync('rsa', { modulusLength: 2048 });
const stranger = generateKeyPairSync('rsa', { modulusLength: 2048 });

function part(value) {
  return Buffer.from(JSON.stringify(value)).toString('base64url');
}

function idToken(claims = {}, { kid = 'k1', key = google.privateKey, alg = 'RS256' } = {}) {
  const body = {
    aud: PROJECT,
    iss: `https://securetoken.google.com/${PROJECT}`,
    sub: 'user-1',
    iat: SECONDS - 10,
    auth_time: SECONDS - 10,
    exp: SECONDS + 3600,
    ...claims,
  };
  const unsigned = `${part({ alg, kid, typ: 'JWT' })}.${part(body)}`;
  const signature = createSign('RSA-SHA256').update(unsigned).sign(key).toString('base64url');
  return `${unsigned}.${signature}`;
}

function keysFetch(calls = []) {
  const jwk = { ...google.publicKey.export({ format: 'jwk' }), kid: 'k1', alg: 'RS256' };
  return async (url) => {
    calls.push(url);
    return Response.json({ keys: [jwk] }, { headers: { 'cache-control': 'public, max-age=600' } });
  };
}

function verifier(clock = { time: NOW }, calls = []) {
  const key = keyStore(keysFetch(calls), () => clock.time);
  return (token) => verifyIdToken(token, PROJECT, key, () => clock.time);
}

test('a good ID token gives its uid', async () => {
  assert.equal(await verifier()(idToken()), 'user-1');
});

test('an expired ID token is refused', async () => {
  assert.equal(await verifier()(idToken({ exp: SECONDS - 1 })), null);
});

test('a token for another project is refused', async () => {
  const check = verifier();
  assert.equal(await check(idToken({ aud: 'other-project' })), null);
  assert.equal(await check(idToken({ iss: 'https://securetoken.google.com/other' })), null);
});

test('a token signed with another key is refused', async () => {
  assert.equal(await verifier()(idToken({}, { key: stranger.privateKey })), null);
  const tampered = idToken().split('.');
  tampered[1] = part({ sub: 'someone-else', aud: PROJECT });
  assert.equal(await verifier()(tampered.join('.')), null);
});

test('an unknown key id or another algorithm is refused', async () => {
  const check = verifier();
  assert.equal(await check(idToken({}, { kid: 'nope' })), null);
  assert.equal(await check(idToken({}, { alg: 'HS256' })), null);
});

test('missing or future claims and junk are refused', async () => {
  const check = verifier();
  assert.equal(await check(idToken({ sub: '' })), null);
  assert.equal(await check(idToken({ iat: SECONDS + 3600 })), null);
  assert.equal(await check(idToken({ auth_time: undefined })), null);
  assert.equal(await check('not.a.jwt'), null);
  assert.equal(await check(null), null);
});

test('keys are cached for their max-age, then fetched again', async () => {
  const clock = { time: NOW };
  const calls = [];
  const check = verifier(clock, calls);
  await check(idToken());
  await check(idToken());
  assert.deepEqual(calls, [KEYS_URL]);
  clock.time += 601_000;
  assert.equal(await check(idToken({ iat: SECONDS + 500, exp: SECONDS + 4000 })), 'user-1');
  assert.equal(calls.length, 2);
});

test('maxAge reads the Cache-Control header', () => {
  assert.equal(maxAge('public, max-age=20552, must-revalidate'), 20552);
  assert.equal(maxAge(null), 0);
});

test('the service-account JWT has the documented shape and signature', () => {
  const jwt = serviceJwt('svc@relay-test.iam.gserviceaccount.com', google.privateKey, NOW);
  const [header, claims, signature] = jwt.split('.');
  const decode = (text) => JSON.parse(Buffer.from(text, 'base64url').toString('utf8'));
  assert.deepEqual(decode(header), { alg: 'RS256', typ: 'JWT' });
  assert.deepEqual(decode(claims), {
    iss: 'svc@relay-test.iam.gserviceaccount.com',
    scope: FCM_SCOPE,
    aud: TOKEN_URL,
    iat: SECONDS,
    exp: SECONDS + 3600,
  });
  const data = Buffer.from(`${header}.${claims}`);
  const valid = verify('RSA-SHA256', data, google.publicKey, Buffer.from(signature, 'base64url'));
  assert.equal(valid, true);
});

test('access tokens are exchanged once and cached until near expiry', async () => {
  const clock = { time: NOW };
  const calls = [];
  const fetchFn = async (url, init) => {
    calls.push({ url, init });
    return Response.json({ access_token: `at-${calls.length}`, expires_in: 3600 });
  };
  const account = { clientEmail: 'svc@x', privateKey: google.privateKey };
  const token = accessTokens(account, fetchFn, () => clock.time);
  assert.equal(await token(), 'at-1');
  assert.equal(await token(), 'at-1');
  assert.equal(calls[0].url, TOKEN_URL);
  const form = new URLSearchParams(calls[0].init.body);
  assert.equal(form.get('grant_type'), 'urn:ietf:params:oauth:grant-type:jwt-bearer');
  assert.equal(form.get('assertion').split('.').length, 3);
  clock.time += 3600_000;
  assert.equal(await token(), 'at-2');
});

test('fcm maps replies to sent, unregistered and failed', async () => {
  let reply;
  let seen;
  const fetchFn = async (url, init) => {
    seen = { url, init };
    return reply();
  };
  const push = fcm(PROJECT, async () => 'access', fetchFn);
  reply = () => Response.json({ name: 'projects/x/messages/1' });
  assert.equal(await push.send({ token: 't' }), 'sent');
  assert.equal(seen.url, `https://fcm.googleapis.com/v1/projects/${PROJECT}/messages:send`);
  assert.equal(seen.init.headers.Authorization, 'Bearer access');
  assert.deepEqual(JSON.parse(seen.init.body), { message: { token: 't' } });
  const dead = { error: { status: 'NOT_FOUND', details: [{ errorCode: 'UNREGISTERED' }] } };
  reply = () => Response.json(dead, { status: 404 });
  assert.equal(await push.send({ token: 't' }), 'unregistered');
  reply = () => Response.json({ error: { status: 'UNAVAILABLE' } }, { status: 503 });
  assert.equal(await push.send({ token: 't' }), 'failed');
  reply = () => {
    throw new Error('offline');
  };
  assert.equal(await push.send({ token: 't' }), 'failed');
});
