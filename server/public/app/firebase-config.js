// Web app settings. Replace every [PLACEHOLDER]; until then the page shows "Not set up yet".
// Firebase console, Project settings, General, Your apps: add a Web app, then copy:
//   apiKey, appId, messagingSenderId, projectId (relay-c9bf6).
// authDomain: this relay's own host name (for example relay.example.com), not
//   relay-c9bf6.firebaseapp.com: vercel.json proxies /__/auth there, which keeps Google
//   sign-in working in Safari and the iPhone Home Screen app.
// vapidKey: Project settings, Cloud Messaging, Web Push certificates, the key pair.
// These values identify the project; they are not secrets.
export const firebaseConfig = {
  apiKey: 'AIzaSyBulS7H_UN3sLQLY8JNbO5zo6hNm_FyHDA',
  authDomain: 'relay-sms-alpha.vercel.app',
  projectId: 'relay-c9bf6',
  appId: '1:997436803146:web:0c2eb812446bd595c7beb3',
  messagingSenderId: '997436803146',
};

export const vapidKey =
  'BGsBBEhHR0wS-VxA8Rrt6GK-bzpmNQlfA--Z7sbGPQ29-EwjyA0tXv_JxfDIgDBKovLG7tPtqALqVCOEeHWyQdU';
