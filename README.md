# Ai-bot-android

Lightweight Android wrapper for [Chat Boy AI](https://github.com/cid0980/Ai-bot) (`https://chat-boy-ai.onrender.com`).

- Normal web users keep using the web app unchanged — they do **not** need this APK.
- Adds a native `RemoteInput` inline-reply notification bridge (`ChatBoyAndroid.notifyWithReply(...)`) that encrypts replies with AES-GCM-256 and posts them straight to `/api/sw-reply`.
- Built exclusively via **GitHub Actions** (`.github/workflows/build-apk.yml`).

## Download APK

Open the latest **Build APK** run in the **Actions** tab and download the `chat-boy-ai-debug-apk` artifact.
