// Shows each pushed text and keeps it for the page. The Firebase SDK is not loaded here: the
// push data is read directly, so exactly one notification appears per text (iOS needs one for
// every push).
importScripts('/app/store.js');

self.addEventListener('install', () => self.skipWaiting());

self.addEventListener('activate', (event) => event.waitUntil(self.clients.claim()));

function readPush(event) {
  try {
    return event.data ? event.data.json() : {};
  } catch {
    return {};
  }
}

async function tellPages() {
  const pages = await self.clients.matchAll({ type: 'window', includeUncontrolled: true });
  for (const page of pages) {
    page.postMessage({ type: 'text' });
  }
}

self.addEventListener('push', (event) => {
  const text = RelayStore.textFromPush(readPush(event), Date.now());
  const shown = self.registration.showNotification(text.sender, {
    body: text.body,
    tag: `text-${text.time}`,
    icon: '/app/icon-192.png',
    data: { url: '/app/' },
  });
  const kept = RelayStore.add(text).then(tellPages).catch(() => {});
  event.waitUntil(Promise.all([shown, kept]));
});

self.addEventListener('notificationclick', (event) => {
  event.notification.close();
  event.waitUntil((async () => {
    const pages = await self.clients.matchAll({ type: 'window', includeUncontrolled: true });
    const open = pages.find((page) => new URL(page.url).pathname.startsWith('/app'));
    return open ? open.focus() : self.clients.openWindow('/app/');
  })());
});
