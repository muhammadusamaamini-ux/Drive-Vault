# DriveVault

A personal Android app that syncs **as many phone folders as you like** to chosen folders on your Google Drive.

- **Multiple folders**: each phone folder goes to its own Drive folder. Sub-folders are copied with the same structure.
- **No file size limit**: big files upload in 8 MB pieces (Google's resumable upload). The only limit is your Drive space.
- **Continues where it stopped**: if the phone switches off, restarts, runs out of battery or loses internet, the sync carries on by itself when it can — even halfway through a big file.
- **Free up space**: per folder, either keep files on the phone or delete them after upload. The "Free up space" screen lets you pick uploaded files to delete. A phone file is only deleted after DriveVault checks that Drive has an identical copy (same size and MD5 fingerprint).
- **Daily sync**: set a time for each folder (e.g. 2:00 AM) and it syncs automatically every day.
- **Wi-Fi only** option, live progress (file, %, speed, time left), activity log.
- **Check for updates**, plus a notification that says what's new when an update is out.

Sync is one way: phone → Drive. Deleting something on Drive never deletes it from the phone.

## Getting the app
Every time the code changes, GitHub builds the app automatically. Open **Releases** and download `DriveVault.apk` from the newest build. After the first install, update from inside the app (Settings → Check for updates).

## One-time Google Cloud setup (about 10 minutes)
Google only lets an app use your Drive after it's registered. This is free.

1. Open https://console.cloud.google.com/projectcreate, name the project `DriveVault`, and create it.
2. Turn on the Drive API: https://console.cloud.google.com/apis/library/drive.googleapis.com → **Enable**.
3. Set up the consent screen: https://console.cloud.google.com/auth/branding
   - App name `DriveVault`, your email as support and developer contact, Audience **External**.
   - Under **Audience**, add your Google account as a **Test user**, then tap **Publish app** (so the sign-in doesn't expire every 7 days). Google will show "unverified app" at sign-in. That's fine for a personal app: tap **Advanced → Go to DriveVault**.
4. Create the Android client: https://console.cloud.google.com/auth/clients/create
   - Application type: **Android**
   - Package name: `com.usama.drivevault`
   - SHA-1: `BE:8F:3B:F1:74:0E:71:BB:D5:75:38:C8:3A:0C:2C:0A:E8:E1:BD:B2`

Nothing needs to be copied back into the app: Google recognises it by the package name and SHA-1.

## First use
1. Install `DriveVault.apk` (allow "Install unknown apps"; if Play Protect blocks it, pause Play Protect while installing).
2. Allow notifications, then tap **Allow** on "Allow background running".
3. **Sign in with Google**, pick the account, and allow Drive access.
4. **+ Add folder** → choose the phone folder → choose (or create) the Drive folder → pick keep/delete and the daily time → Save → Sync now.

Note: Android doesn't let apps pick the root of internal storage, the Download folder root or Android/data. Pick a folder inside them instead (e.g. Download/WhatsApp Documents).
