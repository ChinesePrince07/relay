import { bump, oneLine, truncate } from './relay.js';
import { bearer } from './token.js';

// `My devices`: pure endpoint logic with injected deps:
//   kv, now() in ms, log, verify(idToken) => uid or null, push.send(message) => result.
// Each function returns {status, body}. Devices live in one KV hash per user id, keyed by
// device id. FCM registration tokens are stored (they are the address); sender, body and
// tokens are never logged, and a text is never stored.

export const DEVICES_MAX = 10;
export const PUSHES_PER_DAY = 600;
export const SENDER_MAX = 100;
export const BODY_MAX = 4000;
export const PAYLOAD_MAX = 4096;
export const NAME_MAX = 40;
export const PREVIEW_MAX = 120;
export const PLATFORMS = ['android', 'web'];

const DAY = 86400;
const DEVICE_ID = /^[A-Za-z0-9_-]{8,64}$/;
const FCM_TOKEN = /^[\x21-\x7e]{1,4096}$/;

const ok = (body) => ({ status: 200, body });
const fail = (status, error) => ({ status, body: { error } });

const hashKey = (uid) => `devices:${uid}`;

/** A one-line name of at most [NAME_MAX] characters; `Device` when empty. */
export function cleanName(value) {
  const name = typeof value === 'string' ? oneLine(value).trim() : '';
  return truncate(name || 'Device', NAME_MAX);
}

/** {id: record} for the user; unreadable records are skipped. */
async function readDevices(kv, uid) {
  const raw = (await kv.hgetall(hashKey(uid))) ?? {};
  const devices = {};
  for (const [id, text] of Object.entries(raw)) {
    try {
      devices[id] = JSON.parse(text);
    } catch {
      // A broken record is ignored; the device registers again on its next start.
    }
  }
  return devices;
}

/** What clients may see: no FCM tokens. Most recently seen first. */
export function publicList(devices) {
  return Object.entries(devices)
    .map(([id, d]) => ({ id, name: d.name, platform: d.platform, lastSeen: d.lastSeen }))
    .sort((a, b) => b.lastSeen - a.lastSeen);
}

async function authorize(deps, header) {
  const uid = await deps.verify(bearer(header));
  return uid ? { uid } : { failure: fail(401, 'bad_token') };
}

export async function registerDevice(deps, header, input) {
  const auth = await authorize(deps, header);
  if (auth.failure) {
    deps.log({ route: 'devices/register', status: 401 });
    return auth.failure;
  }
  const { deviceId, platform, fcmToken } = input ?? {};
  const valid = DEVICE_ID.test(deviceId ?? '')
    && PLATFORMS.includes(platform)
    && FCM_TOKEN.test(fcmToken ?? '');
  if (!valid) {
    deps.log({ route: 'devices/register', status: 400 });
    return fail(400, 'bad_request');
  }
  const key = hashKey(auth.uid);
  const devices = await readDevices(deps.kv, auth.uid);
  // The same FCM token under another id is this device after a reinstall: drop the old one.
  for (const [id, d] of Object.entries(devices)) {
    if (id !== deviceId && d.fcmToken === fcmToken) {
      await deps.kv.hdel(key, id);
      delete devices[id];
    }
  }
  if (!(deviceId in devices) && Object.keys(devices).length >= DEVICES_MAX) {
    deps.log({ route: 'devices/register', status: 409 });
    return fail(409, 'too_many_devices');
  }
  const record = { name: cleanName(input.name), platform, fcmToken, lastSeen: deps.now() };
  await deps.kv.hset(key, deviceId, JSON.stringify(record));
  devices[deviceId] = record;
  deps.log({ route: 'devices/register', status: 200 });
  return ok({ devices: publicList(devices) });
}

export async function listDevices(deps, header) {
  const auth = await authorize(deps, header);
  if (auth.failure) {
    deps.log({ route: 'devices/list', status: 401 });
    return auth.failure;
  }
  const devices = await readDevices(deps.kv, auth.uid);
  deps.log({ route: 'devices/list', status: 200 });
  return ok({ devices: publicList(devices) });
}

export async function removeDevice(deps, header, input) {
  const auth = await authorize(deps, header);
  if (auth.failure) {
    deps.log({ route: 'devices/remove', status: 401 });
    return auth.failure;
  }
  if (!DEVICE_ID.test(input?.deviceId ?? '')) {
    deps.log({ route: 'devices/remove', status: 400 });
    return fail(400, 'bad_request');
  }
  await deps.kv.hdel(hashKey(auth.uid), input.deviceId);
  const devices = await readDevices(deps.kv, auth.uid);
  deps.log({ route: 'devices/remove', status: 200 });
  return ok({ devices: publicList(devices) });
}

/** The data plus the short notification web push shows; [fields] are already cleaned. */
export function pushPayload(fields) {
  return {
    data: {
      kind: 'text',
      sender: fields.sender,
      body: fields.body,
      sim: String(fields.sim),
      time: String(fields.time),
      // Not `from`: FCM reserves that data key and rejects the whole message.
      fromId: fields.from,
      fromName: fields.fromName,
    },
    notification: { title: fields.sender, body: truncate(fields.body, PREVIEW_MAX) },
  };
}

export function payloadSize(payload) {
  return Buffer.byteLength(JSON.stringify(payload));
}

/** The payload, with the body cut (ending ` …`) until it fits in [PAYLOAD_MAX] bytes. */
export function fitPayload(fields) {
  const whole = pushPayload(fields);
  if (payloadSize(whole) <= PAYLOAD_MAX) {
    return whole;
  }
  const chars = Array.from(fields.body);
  const cut = (n) => pushPayload({ ...fields, body: chars.slice(0, n).join('') + ' …' });
  // Largest n that fits; the size only grows with n, so a binary search finds it.
  let low = 0;
  let high = chars.length;
  while (low < high) {
    const mid = Math.ceil((low + high) / 2);
    if (payloadSize(cut(mid)) <= PAYLOAD_MAX) {
      low = mid;
    } else {
      high = mid - 1;
    }
  }
  return cut(low);
}

/** One FCM v1 message: data for apps, a notification for web push, high priority. */
export function pushMessage(token, payload) {
  return {
    token,
    data: payload.data,
    android: { priority: 'high' },
    webpush: { headers: { Urgency: 'high' }, notification: payload.notification },
  };
}

function validPush(input) {
  return DEVICE_ID.test(input?.deviceId ?? '')
    && typeof input.sender === 'string'
    && typeof input.body === 'string'
    && Number.isInteger(input.sim) && input.sim >= 0 && input.sim <= 9
    && Number.isFinite(input.time);
}

export async function pushText(deps, header, input) {
  const route = 'devices/push';
  const auth = await authorize(deps, header);
  if (auth.failure) {
    deps.log({ route, status: 401 });
    return auth.failure;
  }
  if (!validPush(input)) {
    deps.log({ route, status: 400 });
    return fail(400, 'bad_request');
  }
  const key = hashKey(auth.uid);
  const devices = await readDevices(deps.kv, auth.uid);
  const others = Object.entries(devices).filter(([id]) => id !== input.deviceId);
  if (others.length === 0) {
    deps.log({ route, status: 409 });
    return fail(409, 'no_devices');
  }
  const day = new Date(deps.now()).toISOString().slice(0, 10);
  const count = await bump(deps.kv, `pushes:${auth.uid}:${day}`, DAY);
  if (count > PUSHES_PER_DAY) {
    deps.log({ route, status: 429 });
    return fail(429, 'limit');
  }
  const self = devices[input.deviceId];
  if (self) {
    const seen = { ...self, lastSeen: deps.now() };
    await deps.kv.hset(key, input.deviceId, JSON.stringify(seen));
  }
  const payload = fitPayload({
    sender: truncate(oneLine(input.sender), SENDER_MAX),
    body: truncate(input.body, BODY_MAX),
    sim: input.sim,
    time: Math.trunc(input.time),
    from: input.deviceId,
    fromName: self?.name ?? 'Another device',
  });
  const results = await Promise.all(
    others.map(([, d]) => deps.push.send(pushMessage(d.fcmToken, payload))),
  );
  let removed = 0;
  for (const [index, result] of results.entries()) {
    if (result === 'unregistered') {
      await deps.kv.hdel(key, others[index][0]);
      removed += 1;
    }
  }
  const sent = results.filter((result) => result === 'sent').length;
  if (sent === 0) {
    const status = removed === others.length ? 409 : 502;
    deps.log({ route, status, removed });
    return status === 409 ? fail(409, 'no_devices') : fail(502, 'push_failed');
  }
  deps.log({ route, status: 200, sent, removed });
  return ok({ sent });
}
