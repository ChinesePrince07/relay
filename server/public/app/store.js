// Received texts, kept only in this browser (IndexedDB), newest 50. A classic script shared by
// the page and the service worker, which can't load ES modules everywhere: it sets
// self.RelayStore.
(function (scope) {
  const DB = 'relay';
  const STORE = 'texts';
  const KEEP = 50;

  /** A received text from FCM's push data; missing fields get safe defaults. */
  function textFromPush(payload, now) {
    const data = (payload && payload.data) || {};
    const note = (payload && payload.notification) || {};
    return {
      sender: String(data.sender || note.title || 'New text'),
      body: String(data.body || note.body || ''),
      fromName: String(data.fromName || ''),
      sim: String(data.sim || ''),
      time: Number(data.time) || now,
    };
  }

  /** Keys to delete so only the newest [keep] remain; [keys] are oldest first. */
  function keysToDrop(keys, keep) {
    return keys.slice(0, Math.max(0, keys.length - keep));
  }

  function open() {
    return new Promise((resolve, reject) => {
      const request = scope.indexedDB.open(DB, 1);
      request.onupgradeneeded = () => {
        request.result.createObjectStore(STORE, { keyPath: 'id', autoIncrement: true });
      };
      request.onsuccess = () => resolve(request.result);
      request.onerror = () => reject(request.error);
    });
  }

  async function run(mode, work) {
    const db = await open();
    try {
      return await new Promise((resolve, reject) => {
        const tx = db.transaction(STORE, mode);
        const result = work(tx.objectStore(STORE));
        tx.oncomplete = () => resolve(result && 'result' in result ? result.result : undefined);
        tx.onerror = () => reject(tx.error);
        tx.onabort = () => reject(tx.error);
      });
    } finally {
      db.close();
    }
  }

  function add(text) {
    return run('readwrite', (store) => {
      store.add(text);
      const keys = store.getAllKeys();
      keys.onsuccess = () => {
        for (const key of keysToDrop(keys.result, KEEP)) {
          store.delete(key);
        }
      };
    });
  }

  /** Newest first. */
  async function list() {
    const all = await run('readonly', (store) => store.getAll());
    return (all || []).reverse();
  }

  function clear() {
    return run('readwrite', (store) => {
      store.clear();
    });
  }

  scope.RelayStore = { KEEP, textFromPush, keysToDrop, add, list, clear };
})(self);
