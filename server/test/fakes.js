// In-memory fakes for kv, mailer, clock and logger.

export function memoryKv() {
  const values = new Map();
  const sets = new Map();
  const hashes = new Map();
  return {
    values,
    async get(key) {
      return values.has(key) ? values.get(key) : null;
    },
    async set(key, value) {
      values.set(key, value);
      return 'OK';
    },
    async incr(key) {
      const next = Number(values.get(key) ?? 0) + 1;
      values.set(key, String(next));
      return next;
    },
    async expire() {
      return 1;
    },
    async del(key) {
      return values.delete(key) ? 1 : 0;
    },
    async sadd(key, member) {
      const set = sets.get(key) ?? new Set();
      sets.set(key, set);
      set.add(member);
      return 1;
    },
    async sismember(key, member) {
      return sets.get(key)?.has(member) ?? false;
    },
    hashes,
    async hset(key, field, value) {
      const hash = hashes.get(key) ?? new Map();
      hashes.set(key, hash);
      hash.set(field, value);
      return 1;
    },
    async hdel(key, field) {
      return hashes.get(key)?.delete(field) ? 1 : 0;
    },
    async hgetall(key) {
      return Object.fromEntries(hashes.get(key) ?? []);
    },
  };
}

/**
 * Deps for the device endpoints. The bearer `uid:<id>` is a valid ID token for user <id>.
 * [results] maps an FCM token to what push.send answers (default 'sent').
 */
export function fakeDeviceDeps() {
  const pushed = [];
  const logs = [];
  const results = new Map();
  const clock = { time: Date.UTC(2026, 0, 1, 12) };
  const deps = {
    kv: memoryKv(),
    now: () => clock.time,
    log: (...args) => logs.push(args),
    verify: async (token) => (token?.startsWith('uid:') ? token.slice(4) : null),
    push: {
      async send(message) {
        pushed.push(message);
        return results.get(message.token) ?? 'sent';
      },
    },
  };
  return { deps, pushed, logs, results, clock };
}

export function fakeDeps() {
  const sent = [];
  const logs = [];
  const clock = { time: Date.UTC(2026, 0, 1, 12) };
  const deps = {
    kv: memoryKv(),
    mailer: {
      fail: false,
      async send(mail) {
        if (this.fail) {
          throw new Error('down');
        }
        sent.push(mail);
      },
    },
    now: () => clock.time,
    secret: 'test-secret-that-is-at-least-32-bytes-long',
    log: (...args) => logs.push(args),
  };
  return { deps, sent, logs, clock };
}

/** The 6-digit code from the last mail sent. */
export function lastCode(sent) {
  return /(\d{6})/.exec(sent.at(-1).text)[1];
}
