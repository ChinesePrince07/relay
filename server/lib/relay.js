import { randomBytes, randomInt } from 'node:crypto';
import { bearer, hmac, sameBytes, signToken, verifyToken } from './token.js';

// Pure endpoint logic. Deps are injected: kv, mailer, now() in ms, secret, log.
// Each function returns {status, body}. Nothing here stores or logs a subject, a message
// body or a full address; logs carry a route, a token id and a status only.

export const CODE_TTL = 600;
export const MAX_ATTEMPTS = 5;
export const CODES_PER_ADDRESS = 3;
export const CODES_PER_IP = 10;
export const SENDS_PER_DAY = 300;
export const SUBJECT_MAX = 200;
export const BODY_MAX = 5000;

const HOUR = 3600;
const DAY = 86400;
const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

const ok = (body) => ({ status: 200, body });
const fail = (status, error) => ({ status, body: { error } });

/** Lowercased, trimmed address, or null when it does not look like one. */
export function cleanEmail(value) {
  if (typeof value !== 'string') {
    return null;
  }
  const email = value.trim().toLowerCase();
  return email.length <= 254 && EMAIL.test(email) ? email : null;
}

/** At most [max] characters (code points); longer text ends with ` …`. */
export function truncate(text, max) {
  const chars = Array.from(text);
  if (chars.length <= max) {
    return text;
  }
  return chars.slice(0, max - 2).join('') + ' …';
}

/** Header-injection guard: CR and LF become spaces. */
export function oneLine(text) {
  return text.replace(/[\r\n]+/g, ' ');
}

/** A key that names a person or an IP without storing it. */
function hashed(deps, kind, value) {
  return `${kind}:${hmac(deps.secret, `${kind}:${value}`).toString('base64url')}`;
}

/** INCR with expiry set on the first hit. Returns the new count. */
export async function bump(kv, key, seconds) {
  const count = await kv.incr(key);
  if (count === 1) {
    await kv.expire(key, seconds);
  }
  return count;
}

function codeHash(deps, challenge, code) {
  return hmac(deps.secret, `${challenge}:${code}`);
}

export async function register(deps, input, ip) {
  const email = cleanEmail(input?.email);
  if (!email) {
    return fail(400, 'bad_email');
  }
  const perIp = await bump(deps.kv, hashed(deps, 'rl-ip', ip || 'unknown'), HOUR);
  const perAddress = await bump(deps.kv, hashed(deps, 'rl-addr', email), HOUR);
  if (perIp > CODES_PER_IP || perAddress > CODES_PER_ADDRESS) {
    deps.log({ route: 'register', status: 429 });
    return fail(429, 'too_many');
  }
  const code = String(randomInt(0, 1_000_000)).padStart(6, '0');
  const challenge = randomBytes(18).toString('base64url');
  const record = {
    hash: codeHash(deps, challenge, code).toString('base64url'),
    email,
    expires: deps.now() + CODE_TTL * 1000,
  };
  await deps.kv.set(`ch:${challenge}`, JSON.stringify(record), CODE_TTL);
  const text = `Your Relay code is ${code}.\n\nIt expires in 10 minutes. `
    + 'If you did not ask for it, ignore this email.';
  try {
    await deps.mailer.send({ to: email, subject: 'Your Relay code', text });
  } catch {
    deps.log({ route: 'register', status: 502 });
    return fail(502, 'mail_failed');
  }
  deps.log({ route: 'register', status: 200 });
  return ok({ challenge });
}

export async function verify(deps, input) {
  const challenge = input?.challenge;
  const code = input?.code;
  if (typeof challenge !== 'string' || typeof code !== 'string' || challenge.length > 64) {
    return fail(400, 'bad_request');
  }
  const key = `ch:${challenge}`;
  const raw = await deps.kv.get(key);
  const record = raw ? JSON.parse(raw) : null;
  if (!record || deps.now() > record.expires) {
    await deps.kv.del(key);
    return fail(410, 'expired');
  }
  // ponytail: attempts count through an atomic INCR key, so parallel guesses can't share one.
  const attempts = await bump(deps.kv, `tries:${challenge}`, CODE_TTL);
  if (attempts > MAX_ATTEMPTS) {
    await deps.kv.del(key);
    deps.log({ route: 'verify', status: 429 });
    return fail(429, 'too_many');
  }
  const given = codeHash(deps, challenge, code.trim());
  if (!sameBytes(given, Buffer.from(record.hash, 'base64url'))) {
    if (attempts >= MAX_ATTEMPTS) {
      await deps.kv.del(key);
      deps.log({ route: 'verify', status: 429 });
      return fail(429, 'too_many');
    }
    deps.log({ route: 'verify', status: 400 });
    return fail(400, 'wrong_code');
  }
  await deps.kv.del(key);
  await deps.kv.del(`tries:${challenge}`);
  const id = randomBytes(12).toString('base64url');
  const iat = Math.floor(deps.now() / 1000);
  const token = signToken({ email: record.email, id, iat }, deps.secret);
  deps.log({ route: 'verify', id, status: 200 });
  return ok({ token, email: record.email });
}

/** The token payload when it is valid and not revoked, else a failure result. */
async function authorize(deps, header) {
  const payload = verifyToken(bearer(header), deps.secret);
  if (!payload) {
    return { failure: fail(401, 'bad_token') };
  }
  if (await deps.kv.sismember('revoked', payload.id)) {
    return { failure: fail(403, 'revoked') };
  }
  return { payload };
}

export async function send(deps, header, input) {
  const auth = await authorize(deps, header);
  if (auth.failure) {
    deps.log({ route: 'send', status: auth.failure.status });
    return auth.failure;
  }
  const { id, email } = auth.payload;
  if (typeof input?.subject !== 'string' || typeof input?.body !== 'string') {
    deps.log({ route: 'send', id, status: 400 });
    return fail(400, 'bad_request');
  }
  const day = new Date(deps.now()).toISOString().slice(0, 10);
  const count = await bump(deps.kv, `sends:${id}:${day}`, DAY);
  if (count > SENDS_PER_DAY) {
    deps.log({ route: 'send', id, status: 429 });
    return fail(429, 'limit');
  }
  const subject = truncate(oneLine(input.subject), SUBJECT_MAX);
  const text = truncate(input.body, BODY_MAX);
  try {
    await deps.mailer.send({ to: email, subject, text });
  } catch {
    deps.log({ route: 'send', id, status: 502 });
    return fail(502, 'mail_failed');
  }
  deps.log({ route: 'send', id, status: 200 });
  return ok({ ok: true });
}

export async function revoke(deps, header) {
  const payload = verifyToken(bearer(header), deps.secret);
  if (!payload) {
    deps.log({ route: 'revoke', status: 401 });
    return fail(401, 'bad_token');
  }
  await deps.kv.sadd('revoked', payload.id);
  deps.log({ route: 'revoke', id: payload.id, status: 200 });
  return ok({ ok: true });
}
