<p align="center">
  <img src="docs/banner.svg" alt="Relay: texts from one phone, on every device you own" width="100%">
</p>

<p align="center">
  <img src="docs/home-glyph.png" width="24%" alt="Home screen in the Glyph look: forwarding is on, with the latest texts below">
  <img src="docs/activity-glyph.png" width="24%" alt="Activity screen: one dot per destination, with Retry on a failed one">
  <img src="docs/setup-glyph.png" width="24%" alt="Setup screen: look, app icon, phone numbers and email">
  <img src="docs/home-material.png" width="24%" alt="Home screen in the Material look">
</p>

<p align="center"><sub>The numbers, addresses and messages in the screenshots are made up.</sub></p>

## What is it?

It's an Android app that when installed on a phone will forward all text messages received by the phone to user specified destinations (other phones via SMS, email addresses, or other devices via free push notifications). It's intended to be used on a spare phone that you have laying around that you don't normally carry with you.

## Features

- **Three kinds of destination.** Any number of phone numbers (SMS), any number of email addresses, and "My devices": a free push to every Android phone, iPhone or browser signed in to your Google account.
- **Rules.** Forward everything, or only certain senders. Keep or drop texts by the words in them. Missed calls can be forwarded too.
- **Activity.** Every text shows one dot per destination, so you can see what was sent and what failed. Failed ones have a Retry button.
- **Dual SIM.** Pick which SIM to forward from.
- **Your own wording.** Change how the forwarded text and the email subject are written.
- **Two looks.** Material and Glyph, each with two app icons. The icon changes with the look.
- **No ads, no subscription, no analytics.**

## Why I made it

I have 3 SIM cards in my possession, 2 of which are on my iPhone as eSIMs. The other SIM card is from China Mobile and it's still a physical SIM since my iPhone does not have a physical SIM slot and I can't get an eSIM for it. Thus, I need to always have this SIM card inside another phone. This phone is currently a Nothing Phone (1) I have lying around in my drawer.

The problem is, I need to be able to receive the texts sent to this phone. For example, if I want to use any Chinese banking or social media app, they will send me a login code via SMS to this phone number. In the past, I've been using a paid app to help me forward the texts from this phone to others. Now, I can use my own app, Relay, and not pay anyone else.

I've set up the app to send me a free push notification to all of my devices signed into my Google account when it receives a text. Now, when I log into my Chinese bank account, I can get the code on my iPhone almost instantly, even though the spare phone is in a drawer.

## Get started

You need Android 8 or newer and the Android SDK.

```sh
git clone https://github.com/ChinesePrince07/relay.git
cd relay
ANDROID_HOME=/path/to/android-sdk ./gradlew assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

Then, on the phone:

1. Open Relay, read the disclosure and agree.
2. In **Setup**, allow the SMS permission.
3. Tap **Add number** and enter a number with its country code, for example `+1 415 555 0142`.
4. Tap **Send a test text**.

When you install the app, forwarding to SMS numbers and email (if you specify an email server to use) will immediately work. In order to use the Google integrated email forwarding or the push notifications to other devices you need to sign in with Google, and that part takes more setup. The Google sign in and push notifications are handled by your own Firebase project and the server in this repo.

### Google sign-in and My devices

1. Create a Firebase project, add an Android app with the package `org.andypandy.relay`, and put its `google-services.json` in `app/`.
2. Deploy the server in `server/` to Vercel. [`server/README.md`](server/README.md) lists the environment variables.
3. Point the app and the web page at your own project:
   - `relayApiBase` in `gradle.properties`
   - `server/public/app/firebase-config.js`
   - the two rewrites in `server/vercel.json`

iPhones get the push through the web page at `/app` on your server, added to the Home Screen.

## Privacy

SMS and email are always forwarded directly to your destinations from the phone. The server does not store any of your messages or the senders of your messages, the server only sends the push notifications to your devices via Google's push messaging service. There are no ads or analytics in the app.

Each SMS you forward is a normal text from your SIM, so your carrier may charge for it. Email and My devices cost nothing.

## Google Play

Unfortunately the app is not available on Google Play yet because Google has put restrictions on which apps are allowed to receive and send SMS messages and I haven't gone through the review process yet. For now you'll have to build and install the APK yourself.

## Tests

```sh
./gradlew testDebugUnitTest lintDebug
cd server && node --test
```

## License

[GPL-3.0](LICENSE). The bundled fonts (Doto, Inter, Roboto Flex, Space Mono) are under the SIL Open Font License; see [`design/licenses`](design/licenses).
