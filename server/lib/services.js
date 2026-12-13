// Real KV (Upstash Redis REST) and mailer (Resend HTTP API), both over global fetch.

/** Upstash REST: POST the command as a JSON array; the reply is {result} or {error}. */
export function upstash(url, token, fetchFn = fetch) {
  async function call(...command) {
    const response = await fetchFn(url, {
      method: 'POST',
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
      body: JSON.stringify(command),
    });
    const reply = await response.json();
    if (!response.ok || reply.error) {
      throw new Error(`kv ${command[0]} failed`);
    }
    return reply.result;
  }
  return {
    get: (key) => call('GET', key),
    set: (key, value, seconds) => call('SET', key, value, 'EX', seconds),
    incr: (key) => call('INCR', key),
    expire: (key, seconds) => call('EXPIRE', key, seconds),
    del: (key) => call('DEL', key),
    sadd: (key, member) => call('SADD', key, member),
    sismember: async (key, member) => (await call('SISMEMBER', key, member)) === 1,
    hset: (key, field, value) => call('HSET', key, field, value),
    hdel: (key, field) => call('HDEL', key, field),
    hgetall: async (key) => pairs(await call('HGETALL', key)),
  };
}

/** Redis replies to HGETALL with [field, value, field, value, ...]. */
export function pairs(list) {
  const object = {};
  for (let i = 0; i + 1 < (list ?? []).length; i += 2) {
    object[list[i]] = list[i + 1];
  }
  return object;
}

/** Resend: POST https://api.resend.com/emails with {from, to, subject, text}. */
export function resend(apiKey, from, fetchFn = fetch) {
  return {
    async send({ to, subject, text }) {
      const response = await fetchFn('https://api.resend.com/emails', {
        method: 'POST',
        headers: { Authorization: `Bearer ${apiKey}`, 'Content-Type': 'application/json' },
        body: JSON.stringify({ from, to: [to], subject, text }),
      });
      if (!response.ok) {
        throw new Error(`mail failed (${response.status})`);
      }
    },
  };
}
