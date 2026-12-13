import { accessTokens, fcm, keyStore, verifyIdToken } from './firebase.js';
import { resend, upstash } from './services.js';

// Turns pure endpoint logic into a Web-standard `POST(request)` handler.

export const BODY_LIMIT = 16 * 1024;

/** Upstash under its own variable names, or the names Vercel's Upstash integration sets. */
function liveKv(env) {
  const url = env.UPSTASH_REDIS_REST_URL || env.KV_REST_API_URL;
  const token = env.UPSTASH_REDIS_REST_TOKEN || env.KV_REST_API_TOKEN;
  return upstash(url, token);
}

/** Deps from the environment, read per request so tests and deploys need no globals. */
export function liveDeps(env = process.env) {
  if (!env.RELAY_SECRET || env.RELAY_SECRET.length < 32) {
    throw new Error('RELAY_SECRET missing or too short');
  }
  return {
    kv: liveKv(env),
    mailer: resend(env.RESEND_API_KEY, env.MAIL_FROM),
    now: () => Date.now(),
    secret: env.RELAY_SECRET,
    log: (entry) => console.log(JSON.stringify(entry)),
  };
}

// Per process, so warm invocations reuse the cached signing keys and FCM access token.
let firebase = null;

/** Deps for the `My devices` endpoints. Throws when a Firebase variable is missing. */
export function devicesDeps(env = process.env) {
  const projectId = env.FIREBASE_PROJECT_ID;
  const clientEmail = env.FIREBASE_CLIENT_EMAIL;
  // Vercel keeps the key on one line with literal \n; PEM needs real line breaks.
  const privateKey = env.FIREBASE_PRIVATE_KEY?.replace(/\\n/g, '\n');
  if (!projectId || !clientEmail || !privateKey) {
    throw new Error('FIREBASE_PROJECT_ID, FIREBASE_CLIENT_EMAIL or FIREBASE_PRIVATE_KEY missing');
  }
  firebase ??= {
    keys: keyStore(),
    tokens: accessTokens({ clientEmail, privateKey }),
  };
  return {
    kv: liveKv(env),
    now: () => Date.now(),
    log: (entry) => console.log(JSON.stringify(entry)),
    verify: (token) => verifyIdToken(token, projectId, firebase.keys, Date.now),
    push: fcm(projectId, firebase.tokens, fetch, (entry) => console.log(JSON.stringify(entry))),
  };
}

/** {value} with the JSON object body, or {status} 413 (too big) / 400 (not a JSON object). */
export async function readJson(request) {
  const declared = Number(request.headers.get('content-length') ?? 0);
  if (declared > BODY_LIMIT) {
    return { status: 413 };
  }
  const text = await request.text();
  if (Buffer.byteLength(text) > BODY_LIMIT) {
    return { status: 413 };
  }
  try {
    const value = JSON.parse(text || '{}');
    const object = value && typeof value === 'object' && !Array.isArray(value);
    return object ? { value } : { status: 400 };
  } catch {
    return { status: 400 };
  }
}

/** First address in x-forwarded-for (set by Vercel), else x-real-ip. */
export function clientIp(request) {
  const forwarded = request.headers.get('x-forwarded-for');
  if (forwarded) {
    return forwarded.split(',')[0].trim();
  }
  return request.headers.get('x-real-ip') ?? '';
}

/** [logic] gets (deps, input, request) and returns {status, body}. */
export function handler(logic, makeDeps = liveDeps) {
  return async (request) => {
    const input = await readJson(request);
    if (input.status) {
      return Response.json({ error: 'bad_request' }, { status: input.status });
    }
    try {
      const result = await logic(makeDeps(), input.value, request);
      return Response.json(result.body, { status: result.status });
    } catch {
      return Response.json({ error: 'server_error' }, { status: 500 });
    }
  };
}
