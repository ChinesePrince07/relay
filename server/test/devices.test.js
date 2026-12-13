import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  DEVICES_MAX,
  PAYLOAD_MAX,
  PUSHES_PER_DAY,
  SENDER_MAX,
  cleanName,
  fitPayload,
  listDevices,
  payloadSize,
  pushText,
  registerDevice,
  removeDevice,
} from '../lib/devices.js';
import { pushPayload } from '../lib/devices.js';
import { handler } from '../lib/http.js';
import { pairs } from '../lib/services.js';
import { fakeDeviceDeps } from './fakes.js';

const ALICE = 'Bearer uid:alice';

function device(n, extra = {}) {
  const base = { deviceId: `device-${n}xx`, name: `Phone ${n}`, platform: 'android' };
  return { ...base, fcmToken: `fcm-${n}`, ...extra };
}

function text(extra = {}) {
  const fields = { deviceId: 'device-1xx', sender: '+15551234567', body: 'Your code is 123456' };
  return { ...fields, sim: 1, time: Date.UTC(2026, 0, 1, 12), ...extra };
}

async function withDevices(fake, count) {
  for (let n = 1; n <= count; n += 1) {
    const reply = await registerDevice(fake.deps, ALICE, device(n));
    assert.equal(reply.status, 200);
  }
}

test('register stores a device and lists it without its FCM token', async () => {
  const fake = fakeDeviceDeps();
  const reply = await registerDevice(fake.deps, ALICE, device(1, { name: '  My\nPixel  ' }));
  assert.equal(reply.status, 200);
  assert.deepEqual(reply.body.devices, [
    { id: 'device-1xx', name: 'My Pixel', platform: 'android', lastSeen: fake.clock.time },
  ]);
  const listed = await listDevices(fake.deps, ALICE);
  assert.deepEqual(listed.body, reply.body);
  assert.ok(!JSON.stringify(listed.body).includes('fcm-1'));
});

test('register refuses a bad token, a bad body and an 11th device', async () => {
  const fake = fakeDeviceDeps();
  assert.equal((await registerDevice(fake.deps, 'Bearer nope', device(1))).status, 401);
  assert.equal((await registerDevice(fake.deps, null, device(1))).status, 401);
  const bad = device(1, { platform: 'ios' });
  assert.equal((await registerDevice(fake.deps, ALICE, bad)).status, 400);
  const shortId = device(1, { deviceId: 'x' });
  assert.equal((await registerDevice(fake.deps, ALICE, shortId)).status, 400);
  await withDevices(fake, DEVICES_MAX);
  const extra = await registerDevice(fake.deps, ALICE, device(DEVICES_MAX + 1));
  assert.equal(extra.status, 409);
  assert.equal(extra.body.error, 'too_many_devices');
  // A device already on the list can still re-register (new token, new name).
  const again = await registerDevice(fake.deps, ALICE, device(3, { fcmToken: 'fcm-new' }));
  assert.equal(again.status, 200);
  assert.equal(again.body.devices.length, DEVICES_MAX);
});

test('the same FCM token under a new id replaces the old record', async () => {
  const fake = fakeDeviceDeps();
  await registerDevice(fake.deps, ALICE, device(1));
  const reply = await registerDevice(fake.deps, ALICE, device(2, { fcmToken: 'fcm-1' }));
  assert.deepEqual(reply.body.devices.map((d) => d.id), ['device-2xx']);
});

test('push fans out to every other device and never to the sender', async () => {
  const fake = fakeDeviceDeps();
  await withDevices(fake, 3);
  const bob = await registerDevice(fake.deps, 'Bearer uid:bob', device(9));
  assert.equal(bob.status, 200);
  const reply = await pushText(fake.deps, ALICE, text());
  assert.deepEqual(reply, { status: 200, body: { sent: 2 } });
  assert.deepEqual(fake.pushed.map((m) => m.token).sort(), ['fcm-2', 'fcm-3']);
  const message = fake.pushed[0];
  assert.deepEqual(message.data, {
    kind: 'text',
    sender: '+15551234567',
    body: 'Your code is 123456',
    sim: '1',
    time: String(Date.UTC(2026, 0, 1, 12)),
    fromId: 'device-1xx',
    fromName: 'Phone 1',
  });
  assert.deepEqual(message.android, { priority: 'high' });
  assert.equal(message.webpush.headers.Urgency, 'high');
  assert.deepEqual(message.webpush.notification, {
    title: '+15551234567',
    body: 'Your code is 123456',
  });
});

test('push with no other device is no_devices', async () => {
  const fake = fakeDeviceDeps();
  await withDevices(fake, 1);
  const reply = await pushText(fake.deps, ALICE, text());
  assert.deepEqual(reply, { status: 409, body: { error: 'no_devices' } });
  assert.equal(fake.pushed.length, 0);
});

test('tokens FCM reports as unregistered are removed', async () => {
  const fake = fakeDeviceDeps();
  await withDevices(fake, 3);
  fake.results.set('fcm-2', 'unregistered');
  const reply = await pushText(fake.deps, ALICE, text());
  assert.deepEqual(reply.body, { sent: 1 });
  const ids = (await listDevices(fake.deps, ALICE)).body.devices.map((d) => d.id).sort();
  assert.deepEqual(ids, ['device-1xx', 'device-3xx']);
  fake.results.set('fcm-3', 'unregistered');
  const last = await pushText(fake.deps, ALICE, text());
  assert.deepEqual(last, { status: 409, body: { error: 'no_devices' } });
  fake.results.clear();
  await withDevices(fake, 2);
  fake.results.set('fcm-2', 'failed');
  const down = await pushText(fake.deps, ALICE, text());
  assert.deepEqual(down, { status: 502, body: { error: 'push_failed' } });
});

test('push stops after the daily limit and starts again the next day', async () => {
  const fake = fakeDeviceDeps();
  await withDevices(fake, 2);
  const key = 'pushes:alice:2026-01-01';
  fake.deps.kv.values.set(key, String(PUSHES_PER_DAY - 1));
  assert.equal((await pushText(fake.deps, ALICE, text())).status, 200);
  const over = await pushText(fake.deps, ALICE, text());
  assert.deepEqual(over, { status: 429, body: { error: 'limit' } });
  fake.clock.time += 86_400_000;
  assert.equal((await pushText(fake.deps, ALICE, text())).status, 200);
});

test('push refuses bad tokens and bad bodies', async () => {
  const fake = fakeDeviceDeps();
  await withDevices(fake, 2);
  assert.equal((await pushText(fake.deps, 'Bearer x', text())).status, 401);
  assert.equal((await pushText(fake.deps, ALICE, text({ body: 5 }))).status, 400);
  assert.equal((await pushText(fake.deps, ALICE, text({ sim: 'one' }))).status, 400);
  assert.equal((await pushText(fake.deps, ALICE, text({ deviceId: '../x' }))).status, 400);
});

test('long senders and bodies are cut so the payload fits in 4 KB', async () => {
  const fake = fakeDeviceDeps();
  await withDevices(fake, 2);
  const body = '😀'.repeat(5000);
  const sender = 'S'.repeat(300);
  await pushText(fake.deps, ALICE, text({ body, sender }));
  const { data, webpush } = fake.pushed[0];
  assert.ok(payloadSize({ data, notification: webpush.notification }) <= PAYLOAD_MAX);
  assert.equal(Array.from(data.sender).length, SENDER_MAX);
  assert.ok(data.sender.endsWith(' …'));
  assert.ok(data.body.endsWith(' …'));
  assert.ok(data.body.startsWith('😀😀'));
  // The cut is as long as the limit allows: one more character would not fit.
  const kept = Array.from(data.body).length - 2;
  const fields = { sender: data.sender, sim: 1, time: 1, from: 'd', fromName: 'n' };
  const bigger = fitPayload({ ...fields, body: '😀'.repeat(kept + 1) });
  assert.ok(payloadSize(bigger) <= PAYLOAD_MAX);
});

test('a short text is sent whole', () => {
  const fields = { sender: 'Bank', body: 'Hi', sim: 2, time: 5, from: 'd', fromName: 'n' };
  assert.equal(fitPayload(fields).data.body, 'Hi');
});

test('nothing logged holds a sender, a body or a token', async () => {
  const fake = fakeDeviceDeps();
  await withDevices(fake, 3);
  fake.results.set('fcm-3', 'unregistered');
  await pushText(fake.deps, ALICE, text({ sender: 'SECRET-SENDER', body: 'SECRET-BODY' }));
  await pushText(fake.deps, 'Bearer uid:eve', text({ body: 'SECRET-BODY' }));
  await pushText(fake.deps, 'Bearer bad-token', text());
  await removeDevice(fake.deps, ALICE, { deviceId: 'device-2xx' });
  const logged = JSON.stringify(fake.logs);
  for (const secret of ['SECRET', 'fcm-', 'uid:', 'bad-token', 'alice']) {
    assert.ok(!logged.includes(secret), `log contains ${secret}`);
  }
  assert.ok(logged.includes('devices/push'));
});

test('remove deletes one device and returns the rest', async () => {
  const fake = fakeDeviceDeps();
  await withDevices(fake, 2);
  const reply = await removeDevice(fake.deps, ALICE, { deviceId: 'device-1xx' });
  assert.deepEqual(reply.body.devices.map((d) => d.id), ['device-2xx']);
  assert.equal((await removeDevice(fake.deps, ALICE, {})).status, 400);
  assert.equal((await removeDevice(fake.deps, 'Bearer x', { deviceId: 'device-2xx' })).status, 401);
});

test('list works as a GET through the shared handler', async () => {
  const fake = fakeDeviceDeps();
  await withDevices(fake, 1);
  const route = handler((deps, input, request) => {
    return listDevices(deps, request.headers.get('authorization'));
  }, () => fake.deps);
  const request = new Request('https://relay.test/api/devices/list', {
    headers: { authorization: ALICE },
  });
  const response = await route(request);
  assert.equal(response.status, 200);
  assert.equal((await response.json()).devices[0].name, 'Phone 1');
});

test('cleanName and HGETALL pairs', () => {
  assert.equal(cleanName(''), 'Device');
  assert.equal(cleanName(7), 'Device');
  assert.equal(Array.from(cleanName('x'.repeat(80))).length, 40);
  assert.deepEqual(pairs(['a', '1', 'b', '2']), { a: '1', b: '2' });
  assert.deepEqual(pairs(null), {});
});

test('push data avoids the key names FCM reserves', () => {
  const fields = { sender: 'Bank', body: 'Hi', sim: 2, time: 5, from: 'd', fromName: 'n' };
  for (const key of Object.keys(pushPayload(fields).data)) {
    assert.equal(/^(from|notification|message_type|google.*|gcm.*)$/.test(key), false, key);
  }
});
