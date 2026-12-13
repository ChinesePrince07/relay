import assert from 'node:assert/strict';
import { test } from 'node:test';
import { register, revoke, send, truncate, verify } from '../lib/relay.js';
import { signToken, verifyToken } from '../lib/token.js';
import { fakeDeps, lastCode } from './fakes.js';

const ADDRESS = 'Someone@Example.COM';

async function signedUp(fake) {
  const { body } = await register(fake.deps, { email: ADDRESS }, '1.2.3.4');
  const result = await verify(fake.deps, { challenge: body.challenge, code: lastCode(fake.sent) });
  return result.body.token;
}

test('register lowercases, emails a 6-digit code and returns a challenge', async () => {
  const fake = fakeDeps();
  const result = await register(fake.deps, { email: ` ${ADDRESS} ` }, '1.2.3.4');
  assert.equal(result.status, 200);
  assert.ok(result.body.challenge.length >= 20);
  assert.equal(fake.sent.length, 1);
  assert.equal(fake.sent[0].to, 'someone@example.com');
  assert.equal(fake.sent[0].subject, 'Your Relay code');
  assert.match(lastCode(fake.sent), /^\d{6}$/);
});

test('register rejects a bad address', async () => {
  const fake = fakeDeps();
  for (const email of ['', 'nope', 'a@b', 'a b@c.d', 42]) {
    const result = await register(fake.deps, { email }, '1.2.3.4');
    assert.equal(result.status, 400);
    assert.equal(result.body.error, 'bad_email');
  }
  assert.equal(fake.sent.length, 0);
});

test('register allows 3 codes per address per hour', async () => {
  const fake = fakeDeps();
  for (let i = 0; i < 3; i++) {
    assert.equal((await register(fake.deps, { email: ADDRESS }, `10.0.0.${i}`)).status, 200);
  }
  const fourth = await register(fake.deps, { email: ADDRESS.toLowerCase() }, '10.0.0.9');
  assert.equal(fourth.status, 429);
  assert.equal(fourth.body.error, 'too_many');
  assert.equal(fake.sent.length, 3);
});

test('register allows 10 codes per IP per hour', async () => {
  const fake = fakeDeps();
  for (let i = 0; i < 10; i++) {
    const result = await register(fake.deps, { email: `p${i}@example.com` }, '9.9.9.9');
    assert.equal(result.status, 200);
  }
  const eleventh = await register(fake.deps, { email: 'q@example.com' }, '9.9.9.9');
  assert.equal(eleventh.status, 429);
  const other = await register(fake.deps, { email: 'q@example.com' }, '8.8.8.8');
  assert.equal(other.status, 200);
});

test('register does not keep addresses or IPs in rate-limit keys', async () => {
  const fake = fakeDeps();
  await register(fake.deps, { email: ADDRESS }, '1.2.3.4');
  for (const key of fake.deps.kv.values.keys()) {
    assert.ok(!key.includes('example'), key);
    assert.ok(!key.includes('1.2.3.4'), key);
  }
});

test('verify with the right code returns a token for the address', async () => {
  const fake = fakeDeps();
  const { body } = await register(fake.deps, { email: ADDRESS }, '1.2.3.4');
  const result = await verify(fake.deps, { challenge: body.challenge, code: lastCode(fake.sent) });
  assert.equal(result.status, 200);
  assert.equal(result.body.email, 'someone@example.com');
  const payload = verifyToken(result.body.token, fake.deps.secret);
  assert.equal(payload.email, 'someone@example.com');
  assert.equal(payload.iat, Math.floor(fake.clock.time / 1000));
  const again = await verify(fake.deps, { challenge: body.challenge, code: lastCode(fake.sent) });
  assert.equal(again.status, 410, 'a used challenge is deleted');
});

test('verify rejects a wrong code', async () => {
  const fake = fakeDeps();
  const { body } = await register(fake.deps, { email: ADDRESS }, '1.2.3.4');
  const wrong = lastCode(fake.sent) === '000000' ? '111111' : '000000';
  const result = await verify(fake.deps, { challenge: body.challenge, code: wrong });
  assert.equal(result.status, 400);
  assert.equal(result.body.error, 'wrong_code');
});

test('verify allows 5 attempts per challenge, then the code is gone', async () => {
  const fake = fakeDeps();
  const { body } = await register(fake.deps, { email: ADDRESS }, '1.2.3.4');
  const code = lastCode(fake.sent);
  const wrong = code === '000000' ? '111111' : '000000';
  for (let i = 0; i < 4; i++) {
    assert.equal((await verify(fake.deps, { challenge: body.challenge, code: wrong })).status, 400);
  }
  const fifth = await verify(fake.deps, { challenge: body.challenge, code: wrong });
  assert.equal(fifth.status, 429);
  const right = await verify(fake.deps, { challenge: body.challenge, code });
  assert.notEqual(right.status, 200, 'even the right code fails after 5 tries');
});

test('codes expire after 10 minutes', async () => {
  const fake = fakeDeps();
  const { body } = await register(fake.deps, { email: ADDRESS }, '1.2.3.4');
  fake.clock.time += 10 * 60 * 1000 + 1;
  const result = await verify(fake.deps, { challenge: body.challenge, code: lastCode(fake.sent) });
  assert.equal(result.status, 410);
  assert.equal(result.body.error, 'expired');
});

test('verify rejects an unknown challenge', async () => {
  const fake = fakeDeps();
  const result = await verify(fake.deps, { challenge: 'nope', code: '123456' });
  assert.equal(result.status, 410);
});

test('tokens sign, verify, and fail when tampered', () => {
  const secret = 'another-secret-that-is-at-least-32-bytes';
  const token = signToken({ email: 'a@b.co', id: 'abc', iat: 1 }, secret);
  assert.match(token, /^v1\.[\w-]+\.[\w-]+$/);
  assert.deepEqual(verifyToken(token, secret), { email: 'a@b.co', id: 'abc', iat: 1 });
  const [, body, mac] = token.split('.');
  const forged = Buffer.from(JSON.stringify({ email: 'x@evil.co', id: 'abc', iat: 1 }));
  assert.equal(verifyToken(`v1.${forged.toString('base64url')}.${mac}`, secret), null);
  assert.equal(verifyToken(`v1.${body}.${mac.slice(0, -2)}AA`, secret), null);
  assert.equal(verifyToken(`v2.${body}.${mac}`, secret), null);
  assert.equal(verifyToken(token, 'wrong-secret-wrong-secret-wrong-secret'), null);
  assert.equal(verifyToken('garbage', secret), null);
  assert.equal(verifyToken(undefined, secret), null);
});

test('send emails only the address inside the token', async () => {
  const fake = fakeDeps();
  const token = await signedUp(fake);
  const input = { subject: 'SIM 1 / +1555', body: 'hello', to: 'attacker@evil.co' };
  const result = await send(fake.deps, `Bearer ${token}`, input);
  assert.equal(result.status, 200);
  assert.deepEqual(result.body, { ok: true });
  assert.deepEqual(fake.sent.at(-1), {
    to: 'someone@example.com',
    subject: 'SIM 1 / +1555',
    text: 'hello',
  });
});

test('send rejects a missing or bad token', async () => {
  const fake = fakeDeps();
  const token = await signedUp(fake);
  assert.equal((await send(fake.deps, undefined, { subject: 's', body: 'b' })).status, 401);
  const tampered = await send(fake.deps, `Bearer ${token}x`, { subject: 's', body: 'b' });
  assert.equal(tampered.status, 401);
  assert.equal((await send(fake.deps, token, { subject: 's', body: 'b' })).status, 401);
});

test('revoke stops later sends', async () => {
  const fake = fakeDeps();
  const token = await signedUp(fake);
  assert.equal((await revoke(fake.deps, `Bearer ${token}`)).status, 200);
  const result = await send(fake.deps, `Bearer ${token}`, { subject: 's', body: 'b' });
  assert.equal(result.status, 403);
  assert.equal(result.body.error, 'revoked');
  assert.equal((await revoke(fake.deps, 'Bearer bad')).status, 401);
});

test('send allows 300 per token per day', async () => {
  const fake = fakeDeps();
  const token = await signedUp(fake);
  for (let i = 0; i < 300; i++) {
    const result = await send(fake.deps, `Bearer ${token}`, { subject: 's', body: 'b' });
    assert.equal(result.status, 200);
  }
  const over = await send(fake.deps, `Bearer ${token}`, { subject: 's', body: 'b' });
  assert.equal(over.status, 429);
  assert.equal(over.body.error, 'limit');
  fake.clock.time += 24 * 3600 * 1000;
  const tomorrow = await send(fake.deps, `Bearer ${token}`, { subject: 's', body: 'b' });
  assert.equal(tomorrow.status, 200);
});

test('send truncates subject at 200 and body at 5000 with an ellipsis', async () => {
  const fake = fakeDeps();
  const token = await signedUp(fake);
  const input = { subject: 'S'.repeat(300), body: 'B'.repeat(6000) };
  await send(fake.deps, `Bearer ${token}`, input);
  const mail = fake.sent.at(-1);
  assert.equal(mail.subject.length, 200);
  assert.ok(mail.subject.endsWith(' …'));
  assert.equal(mail.text.length, 5000);
  assert.ok(mail.text.endsWith(' …'));
  assert.equal(truncate('short', 200), 'short');
  assert.equal(Array.from(truncate('😀'.repeat(10), 5)).length, 5);
});

test('send strips CR and LF from the subject', async () => {
  const fake = fakeDeps();
  const token = await signedUp(fake);
  const input = { subject: 'Hi\r\nBcc: victim@example.com\nX', body: 'line 1\nline 2' };
  await send(fake.deps, `Bearer ${token}`, input);
  const mail = fake.sent.at(-1);
  assert.ok(!/[\r\n]/.test(mail.subject));
  assert.equal(mail.subject, 'Hi Bcc: victim@example.com X');
  assert.equal(mail.text, 'line 1\nline 2', 'the body keeps its line breaks');
});

test('send reports a mail provider failure so the app retries', async () => {
  const fake = fakeDeps();
  const token = await signedUp(fake);
  fake.deps.mailer.fail = true;
  const result = await send(fake.deps, `Bearer ${token}`, { subject: 's', body: 'b' });
  assert.equal(result.status, 502);
});

test('the logger never sees a subject, a body or an address', async () => {
  const fake = fakeDeps();
  const token = await signedUp(fake);
  const subject = 'Secret subject 9f2c';
  const body = 'Secret body 7d1e';
  await send(fake.deps, `Bearer ${token}`, { subject, body });
  await send(fake.deps, 'Bearer nope', { subject, body });
  await register(fake.deps, { email: 'other@example.org' }, '5.6.7.8');
  await revoke(fake.deps, `Bearer ${token}`);
  await send(fake.deps, `Bearer ${token}`, { subject, body });
  assert.ok(fake.logs.length >= 5);
  const logged = JSON.stringify(fake.logs);
  for (const secret of [subject, body, 'someone', 'example', 'other@', token]) {
    assert.ok(!logged.includes(secret), `log contains ${secret}`);
  }
});
