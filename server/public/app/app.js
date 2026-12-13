import { initializeApp } from 'https://www.gstatic.com/firebasejs/13.5.0/firebase-app.js';
import {
  GoogleAuthProvider,
  getAuth,
  getRedirectResult,
  onAuthStateChanged,
  signInWithPopup,
  signInWithRedirect,
  signOut,
} from 'https://www.gstatic.com/firebasejs/13.5.0/firebase-auth.js';
import {
  deleteToken,
  getMessaging,
  getToken,
  isSupported,
} from 'https://www.gstatic.com/firebasejs/13.5.0/firebase-messaging.js';
import { firebaseConfig, vapidKey } from './firebase-config.js';
import { defaultName, errorText, isConfigured, isIos, screenFor } from './logic.js';

// The web receiver for `My devices`: sign in, allow notifications, register, list texts.
// Texts arrive through the service worker; this page only reads what it kept.

const ID_KEY = 'relay-device-id';
const NAME_KEY = 'relay-device-name';
const REGISTERED_KEY = 'relay-registered';

const $ = (id) => document.getElementById(id);
const ios = isIos(navigator.userAgent, navigator.platform, navigator.maxTouchPoints);
const standalone = navigator.standalone === true
  || window.matchMedia('(display-mode: standalone)').matches;

// Storage can be blocked (private mode); the page still works for this visit.
function load(key) {
  try {
    return localStorage.getItem(key);
  } catch {
    return null;
  }
}

function save(key, value) {
  try {
    if (value === null) {
      localStorage.removeItem(key);
    } else {
      localStorage.setItem(key, value);
    }
  } catch {
    // Not kept; the next visit asks again.
  }
}

function deviceId() {
  let id = load(ID_KEY);
  if (!id) {
    id = crypto.randomUUID();
    save(ID_KEY, id);
  }
  return id;
}

const state = {
  configured: isConfigured(firebaseConfig, vapidKey),
  ios,
  standalone,
  supported: false,
  signedIn: false,
  permission: 'Notification' in window ? Notification.permission : 'denied',
  registered: load(REGISTERED_KEY) === '1',
};

let auth = null;
let messaging = null;
let worker = null;

function showError(text) {
  $('error').textContent = text ?? '';
}

function render() {
  const screen = screenFor(state);
  for (const section of document.querySelectorAll('[data-screen]')) {
    section.hidden = section.dataset.screen !== screen;
  }
  const user = auth?.currentUser;
  $('account').textContent = user?.email ? `Signed in as ${user.email}` : '';
  const denied = state.permission === 'denied';
  $('allow').hidden = denied;
  const granted = state.permission === 'granted';
  $('allow').textContent = granted ? 'Get texts here' : 'Allow notifications';
  $('notify-text').textContent = denied
    ? 'Notifications are blocked for this site. Allow them in your browser settings, then reload.'
    : 'Allow notifications so texts from your phone show up here.';
  if (screen === 'ready') {
    $('name').value = load(NAME_KEY) ?? defaultName(navigator.userAgent, ios);
    showTexts();
  }
}

function when(ms) {
  const date = new Date(ms);
  const today = new Date().toDateString() === date.toDateString();
  const options = today
    ? { hour: '2-digit', minute: '2-digit' }
    : { month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit' };
  return date.toLocaleString(undefined, options);
}

async function showTexts() {
  const texts = await RelayStore.list().catch(() => []);
  const list = $('texts');
  list.replaceChildren();
  for (const text of texts) {
    const item = document.createElement('li');
    const row = document.createElement('div');
    row.className = 'row';
    const sender = document.createElement('span');
    sender.className = 'sender';
    sender.textContent = text.sender;
    const time = document.createElement('span');
    time.className = 'time';
    time.textContent = when(text.time);
    row.append(sender, time);
    const body = document.createElement('div');
    body.className = 'body';
    body.textContent = text.body;
    item.append(row, body);
    if (text.fromName) {
      const from = document.createElement('div');
      from.className = 'muted';
      from.textContent = `From ${text.fromName}`;
      item.append(from);
    }
    list.append(item);
  }
  $('empty').hidden = texts.length > 0;
}

/** POST or GET to the relay's device API with this user's ID token. */
async function api(path, body) {
  const token = await auth.currentUser.getIdToken();
  let response;
  try {
    response = await fetch(`/api/devices/${path}`, {
      method: body ? 'POST' : 'GET',
      headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
      body: body ? JSON.stringify(body) : undefined,
    });
  } catch {
    throw new Error(errorText(0));
  }
  const reply = await response.json().catch(() => ({}));
  if (!response.ok) {
    throw new Error(errorText(response.status, reply.error));
  }
  return reply;
}

async function register() {
  const fcmToken = await getToken(messaging, { vapidKey, serviceWorkerRegistration: worker });
  const name = load(NAME_KEY) ?? defaultName(navigator.userAgent, ios);
  await api('register', { deviceId: deviceId(), name, platform: 'web', fcmToken });
  save(REGISTERED_KEY, '1');
  state.registered = true;
}

/** Removes this device from the server and stops its pushes. Best effort. */
async function unregister() {
  await api('remove', { deviceId: deviceId() }).catch(() => {});
  await deleteToken(messaging).catch(() => {});
  await RelayStore.clear().catch(() => {});
  save(REGISTERED_KEY, null);
  state.registered = false;
}

function busy(button, work) {
  return async () => {
    button.disabled = true;
    showError('');
    try {
      await work();
    } catch (e) {
      showError(e?.message || 'Something went wrong. Try again.');
    }
    button.disabled = false;
    render();
  };
}

function wire() {
  $('sign-in').addEventListener('click', busy($('sign-in'), async () => {
    const provider = new GoogleAuthProvider();
    // Popups don't come back to a Home Screen app; a redirect does.
    if (standalone || ios) {
      await signInWithRedirect(auth, provider);
    } else {
      await signInWithPopup(auth, provider);
    }
  }));
  $('allow').addEventListener('click', busy($('allow'), async () => {
    // Asked inside the tap: iOS only shows the prompt for a user gesture.
    state.permission = await Notification.requestPermission();
    if (state.permission === 'granted') {
      await register();
    }
  }));
  $('remove').addEventListener('click', busy($('remove'), unregister));
  for (const button of document.querySelectorAll('[data-action="sign-out"]')) {
    button.addEventListener('click', busy(button, async () => {
      await unregister();
      await signOut(auth);
    }));
  }
  $('name').addEventListener('change', async () => {
    const name = $('name').value.trim() || defaultName(navigator.userAgent, ios);
    save(NAME_KEY, name);
    await register().catch((e) => showError(e.message));
  });
  navigator.serviceWorker?.addEventListener('message', (event) => {
    if (event.data?.type === 'text') {
      showTexts();
    }
  });
}

async function start() {
  if (!state.configured || (ios && !standalone)) {
    render();
    return;
  }
  const app = initializeApp(firebaseConfig);
  auth = getAuth(app);
  state.supported = 'serviceWorker' in navigator && 'Notification' in window
    && await isSupported().catch(() => false);
  if (state.supported) {
    worker = await navigator.serviceWorker.register('/app/firebase-messaging-sw.js', {
      scope: '/app/',
    });
    messaging = getMessaging(app);
  }
  wire();
  await getRedirectResult(auth).catch((e) => showError(e?.message || 'Sign-in failed.'));
  onAuthStateChanged(auth, async (user) => {
    state.signedIn = Boolean(user);
    if (user && state.supported && state.permission === 'granted' && state.registered) {
      // Refreshes the FCM token and `last seen`; tokens can change between visits.
      await register().catch((e) => showError(e.message));
    }
    render();
  });
}

start().catch(() => {
  showError('Something went wrong. Reload the page.');
});
