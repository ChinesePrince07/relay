# Relay server

Small Vercel project that backs the app's `Use another email` and `My devices` options.
Node 22, ES modules, zero runtime dependencies (global `fetch`, `node:crypto`).

- `api/register.js`, `api/verify.js`, `api/send.js`, `api/revoke.js`: thin `POST` handlers.
- `lib/relay.js`: all endpoint logic as pure functions with injected `kv`, `mailer`, `now`,
  `secret` and `log`.
- `lib/services.js`: Upstash Redis REST client and Resend mailer.
- `api/devices/register.js`, `push.js`, `remove.js` (`POST`) and `list.js` (`GET`): `My devices`.
- `lib/devices.js`: the device endpoints as pure functions with injected `kv`, `now`, `log`,
  `verify` (Firebase ID token to uid) and `push` (one FCM send).
- `lib/firebase.js`: Firebase ID token checks (Google's public keys, cached per their
  `Cache-Control`), the service-account OAuth JWT and FCM HTTP v1 sends.
- `public/app/`: the web receiver for iPhone (Home Screen app) and other browsers, at `/app`.
  Fill in `public/app/firebase-config.js` before deploying. `vercel.json` proxies `/__/auth`
  and `/__/firebase` to `relay-c9bf6.firebaseapp.com` so Google sign-in works in Safari.
- `public/privacy.html`: privacy policy, served at `/privacy` (`cleanUrls` in `vercel.json`).

Tests: `cd server && node --test`.

## Environment variables

Set these in the Vercel project. Never commit their values.

| Name | What |
| --- | --- |
| `RELAY_SECRET` | HMAC key for codes, tokens and hashed rate-limit keys. 32+ random bytes, e.g. `openssl rand -base64 48`. Changing it invalidates every device token. |
| `RESEND_API_KEY` | Resend API key with sending access. |
| `MAIL_FROM` | Sender, e.g. `Relay <relay@example.com>`, on a domain verified in Resend. |
| `UPSTASH_REDIS_REST_URL` | Upstash Redis REST URL. |
| `UPSTASH_REDIS_REST_TOKEN` | Upstash Redis REST token (read-write). |
| `FIREBASE_PROJECT_ID` | Firebase project ID, `relay-c9bf6`. ID tokens must be issued for it. |
| `FIREBASE_CLIENT_EMAIL` | `client_email` from a Firebase service-account key (Project settings, Service accounts, Generate new private key). |
| `FIREBASE_PRIVATE_KEY` | `private_key` from the same key file, PEM. Pasting it with literal `\n` is fine. |

## Endpoints

All `POST`, JSON in and out, body at most 16 KB. Errors are `{error}` with these codes:

| Endpoint | Success | Errors |
| --- | --- | --- |
| `/api/register` `{email}` | `{challenge}` | 400 `bad_email`, 429 `too_many`, 502 `mail_failed` |
| `/api/verify` `{challenge, code}` | `{token, email}` | 400 `wrong_code`, 410 `expired`, 429 `too_many` |
| `/api/send` bearer, `{subject, body}` | `{ok: true}` | 401 `bad_token`, 403 `revoked`, 429 `limit`, 502 `mail_failed` |
| `/api/revoke` bearer | `{ok: true}` | 401 `bad_token` |

`My devices` endpoints take `Authorization: Bearer <Firebase ID token>`:

| Endpoint | Success | Errors |
| --- | --- | --- |
| `POST /api/devices/register` `{deviceId, name, platform, fcmToken}` | `{devices}` | 400 `bad_request`, 401 `bad_token`, 409 `too_many_devices` |
| `GET /api/devices/list` | `{devices}` | 401 `bad_token` |
| `POST /api/devices/remove` `{deviceId}` | `{devices}` | 400 `bad_request`, 401 `bad_token` |
| `POST /api/devices/push` `{deviceId, sender, body, sim, time}` | `{sent}` | 400 `bad_request`, 401 `bad_token`, 409 `no_devices`, 429 `limit`, 502 `push_failed` |

`devices` is `[{id, name, platform, lastSeen}]`, newest first; FCM tokens never leave the
server. `platform` is `android` or `web`. A push goes to every device of the user except
`deviceId`, as an FCM data message (`kind, sender, body, sim, time, from, fromName`) plus a
`webpush.notification`, high priority. Tokens FCM reports as `UNREGISTERED` are removed.
Limits: 10 devices per user, 600 pushes per user per UTC day, sender 100 and body 4000
characters, and the body is cut further (ending ` …`) until the payload fits in 4096 bytes.
Senders, bodies and tokens are never stored or logged; FCM registration tokens are stored
because they are each device's address.

Email limits: 3 codes per address and 10 per IP per hour, 5 tries per code, codes live 10 minutes,
300 sends per token per UTC day, subject 200 and body 5000 characters (longer ends with ` …`).
