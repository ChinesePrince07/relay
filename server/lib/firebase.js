import { createPublicKey, createSign, verify as verifySignature } from 'node:crypto';

// Firebase without the Admin SDK: ID token checks and FCM HTTP v1 sends, over an injected
// fetch and clock. Nothing here logs or keeps a token beyond the cached access token.

// The same keys as the x509 list in Firebase's docs, served as JWKs so node:crypto reads them.
export const KEYS_URL =
  'https://www.googleapis.com/service_accounts/v1/jwk/securetoken@system.gserviceaccount.com';
export const TOKEN_URL = 'https://oauth2.googleapis.com/token';
export const FCM_SCOPE = 'https://www.googleapis.com/auth/firebase.messaging';

// Tolerated clock difference for `iat` and `auth_time`, so a token minted a second "in the
// future" by Google's clock is not refused.
export const SKEW_SECONDS = 60;

function decodePart(part) {
  return JSON.parse(Buffer.from(part, 'base64url').toString('utf8'));
}

function encodePart(value) {
  return Buffer.from(JSON.stringify(value)).toString('base64url');
}

/** max-age in seconds from a Cache-Control header, 0 when there is none. */
export function maxAge(header) {
  const match = /max-age=(\d+)/.exec(header ?? '');
  return match ? Number(match[1]) : 0;
}

/** kid => public key lookups, refetched only once the cached set's max-age has passed. */
export function keyStore(fetchFn = fetch, now = Date.now) {
  let cached = { keys: new Map(), until: 0 };
  return async (kid) => {
    if (now() >= cached.until) {
      const response = await fetchFn(KEYS_URL);
      if (!response.ok) {
        throw new Error(`keys fetch failed (${response.status})`);
      }
      const reply = await response.json();
      const keys = new Map();
      for (const jwk of reply.keys ?? []) {
        keys.set(jwk.kid, createPublicKey({ key: jwk, format: 'jwk' }));
      }
      const seconds = maxAge(response.headers.get('cache-control'));
      cached = { keys, until: now() + seconds * 1000 };
    }
    return cached.keys.get(kid) ?? null;
  };
}

/**
 * The user id (`sub`) of a valid Firebase ID token for [projectId], else null. Checks RS256,
 * a known kid, the signature, aud, iss, sub, exp, iat and auth_time, as Firebase documents.
 */
export async function verifyIdToken(token, projectId, key, now) {
  if (typeof token !== 'string' || token.length > 4096) {
    return null;
  }
  const parts = token.split('.');
  if (parts.length !== 3) {
    return null;
  }
  let header;
  let claims;
  try {
    header = decodePart(parts[0]);
    claims = decodePart(parts[1]);
  } catch {
    return null;
  }
  if (header?.alg !== 'RS256' || typeof header.kid !== 'string') {
    return null;
  }
  const publicKey = await key(header.kid);
  if (!publicKey) {
    return null;
  }
  const signed = Buffer.from(`${parts[0]}.${parts[1]}`);
  const signature = Buffer.from(parts[2], 'base64url');
  let valid = false;
  try {
    valid = verifySignature('RSA-SHA256', signed, publicKey, signature);
  } catch {
    valid = false;
  }
  if (!valid) {
    return null;
  }
  const seconds = Math.floor(now() / 1000);
  const sub = claims?.sub;
  const checks = [
    claims.aud === projectId,
    claims.iss === `https://securetoken.google.com/${projectId}`,
    typeof sub === 'string' && sub.length > 0 && sub.length <= 128,
    typeof claims.exp === 'number' && claims.exp > seconds,
    typeof claims.iat === 'number' && claims.iat <= seconds + SKEW_SECONDS,
    typeof claims.auth_time === 'number' && claims.auth_time <= seconds + SKEW_SECONDS,
  ];
  return checks.every(Boolean) ? sub : null;
}

/** The signed OAuth assertion a service account trades for an FCM access token. */
export function serviceJwt(clientEmail, privateKey, nowMs) {
  const iat = Math.floor(nowMs / 1000);
  const header = { alg: 'RS256', typ: 'JWT' };
  const claims = { iss: clientEmail, scope: FCM_SCOPE, aud: TOKEN_URL, iat, exp: iat + 3600 };
  const unsigned = `${encodePart(header)}.${encodePart(claims)}`;
  const signature = createSign('RSA-SHA256').update(unsigned).sign(privateKey);
  return `${unsigned}.${signature.toString('base64url')}`;
}

/** Returns a function giving an access token, cached until a minute before it expires. */
export function accessTokens(account, fetchFn = fetch, now = Date.now) {
  let cached = { token: null, until: 0 };
  return async () => {
    if (cached.token && now() < cached.until) {
      return cached.token;
    }
    const assertion = serviceJwt(account.clientEmail, account.privateKey, now());
    const body = new URLSearchParams({
      grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer',
      assertion,
    });
    const response = await fetchFn(TOKEN_URL, {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: body.toString(),
    });
    if (!response.ok) {
      throw new Error(`token exchange failed (${response.status})`);
    }
    const reply = await response.json();
    const seconds = Number(reply.expires_in ?? 3600);
    cached = { token: reply.access_token, until: now() + (seconds - 60) * 1000 };
    return cached.token;
  };
}

/** FCM HTTP v1. send() answers 'sent', 'unregistered' (token is dead) or 'failed'. */
export function fcm(projectId, accessToken, fetchFn = fetch, log = () => {}) {
  const url = `https://fcm.googleapis.com/v1/projects/${projectId}/messages:send`;
  return {
    async send(message) {
      try {
        const response = await fetchFn(url, {
          method: 'POST',
          headers: {
            Authorization: `Bearer ${await accessToken()}`,
            'Content-Type': 'application/json',
          },
          body: JSON.stringify({ message }),
        });
        if (response.ok) {
          return 'sent';
        }
        const reply = await response.json().catch(() => ({}));
        const codes = (reply.error?.details ?? []).map((detail) => detail.errorCode);
        // Why FCM refused: status words only, never the token or the text.
        const why = String(reply.error?.message ?? '').slice(0, 160);
        log({ route: 'fcm', http: response.status, error: reply.error?.status, codes, why });
        return codes.includes('UNREGISTERED') ? 'unregistered' : 'failed';
      } catch (error) {
        log({ route: 'fcm', thrown: String(error?.message ?? error).slice(0, 160) });
        return 'failed';
      }
    },
  };
}
