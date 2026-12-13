// Pure rules for the web app, kept apart from Firebase so `node --test` can check them.

export const PLACEHOLDER = '[PLACEHOLDER]';

/** True once every config value and the VAPID key have been filled in. */
export function isConfigured(config, vapidKey) {
  const values = [...Object.values(config ?? {}), vapidKey];
  return values.every((v) => typeof v === 'string' && v.length > 0 && !v.includes(PLACEHOLDER));
}

/** iPadOS reports itself as a Mac with touch points. */
export function isIos(userAgent, platform, touchPoints) {
  return /iPhone|iPad|iPod/.test(userAgent) || (platform === 'MacIntel' && touchPoints > 1);
}

/**
 * Which screen to show. On an iPhone the Home Screen step comes first: Safari and the Home
 * Screen app keep separate storage, and only the Home Screen app may get notifications.
 */
export function screenFor(s) {
  if (!s.configured) {
    return 'setup';
  }
  if (s.ios && !s.standalone) {
    return 'home-screen';
  }
  if (!s.supported) {
    return 'unsupported';
  }
  if (!s.signedIn) {
    return 'signed-out';
  }
  if (s.permission !== 'granted' || !s.registered) {
    return 'notifications';
  }
  return 'ready';
}

/** A first name for this browser; the person can change it. */
export function defaultName(userAgent, ios) {
  if (/iPhone/.test(userAgent)) {
    return 'iPhone';
  }
  if (/iPad/.test(userAgent) || ios) {
    return 'iPad';
  }
  if (/Android/.test(userAgent)) {
    return 'Android browser';
  }
  if (/Macintosh/.test(userAgent)) {
    return 'Mac';
  }
  if (/Windows/.test(userAgent)) {
    return 'Windows PC';
  }
  return 'Browser';
}

/** Short text for a failed call to the relay server. */
export function errorText(status, error) {
  if (status === 401) {
    return 'Sign in again.';
  }
  if (error === 'too_many_devices') {
    return 'This account already has 10 devices. Remove one first.';
  }
  if (status === 0) {
    return 'No connection. Try again.';
  }
  return `Server error (${status}). Try again.`;
}
