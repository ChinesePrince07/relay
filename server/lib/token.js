import { createHmac, timingSafeEqual } from 'node:crypto';

// Device tokens: v1.<base64url(JSON {email, id, iat})>.<base64url(HMAC-SHA256)>. No expiry;
// revoked ids live in a KV set and are checked on send.

export function hmac(secret, text) {
  return createHmac('sha256', secret).update(text).digest();
}

/** Constant-time compare of two Buffers of any length. */
export function sameBytes(a, b) {
  if (a.length !== b.length) {
    return false;
  }
  return timingSafeEqual(a, b);
}

export function signToken(payload, secret) {
  const body = Buffer.from(JSON.stringify(payload)).toString('base64url');
  const mac = hmac(secret, `v1.${body}`).toString('base64url');
  return `v1.${body}.${mac}`;
}

/** The payload, or null when the token is malformed or its MAC does not match. */
export function verifyToken(token, secret) {
  if (typeof token !== 'string') {
    return null;
  }
  const parts = token.split('.');
  if (parts.length !== 3 || parts[0] !== 'v1') {
    return null;
  }
  const expected = hmac(secret, `v1.${parts[1]}`);
  const given = Buffer.from(parts[2], 'base64url');
  if (!sameBytes(expected, given)) {
    return null;
  }
  try {
    const payload = JSON.parse(Buffer.from(parts[1], 'base64url').toString('utf8'));
    const ok = typeof payload.email === 'string' && typeof payload.id === 'string';
    return ok ? payload : null;
  } catch {
    return null;
  }
}

/** The token from an `Authorization: Bearer <token>` header, or null. */
export function bearer(header) {
  const match = /^Bearer (\S+)$/.exec(header ?? '');
  return match ? match[1] : null;
}
