# QuickRecord

**Start recording video in one second, straight from the lock screen, without unlocking.** Double-press the power button, even with the screen off, or tap a Quick Settings tile. A volume-button gesture is an optional extra.

Every recording is saved in crash-safe pieces, fingerprinted, and documented, so you can show later that it hasn't been changed.

Built for **GrapheneOS** and Android 14 or newer (double-press power needs Android 16). In English and Hebrew. No internet access, no accounts, no tracking.

Made in Israel 🇮🇱

---

## Features

**Start fast**
- **Double-press power:** start or stop recording from a dark, locked screen. Your camera keeps its lock-screen shortcut.
- **Quick Settings tile:** one tap on the lock screen starts recording, a second tap stops and saves. The phone stays locked.
- **Volume-button shortcut (optional, screen on only):** start and stop without looking. Choose your gesture: 3× or 2× Volume Down, 3× or 2× Volume Up, either button 3×, alternate 3× (Up, Down, Up or Down, Up, Down), double tap then confirm (two quick presses, a short buzz, one more press), or Up and Down together. Your volume buttons keep working normally.
- **Big record button** in the app, with pause, resume and flashlight controls.

**Record safely**
- **Crash-safe pieces:** long recordings are saved as files of about 5 minutes each (you choose the length), one straight after the other with no gap. If the phone crashes or the battery dies, only the last few minutes are at risk.
- **Keeps going:** if the camera can't start, or another app takes it halfway, QuickRecord goes on with sound only.
- **Ready again at once:** a new recording can start while the last one is still being fingerprinted.
- **Unlock to stop (optional):** on the lock screen, stopping or pausing asks for your PIN or fingerprint, so someone holding your phone can't end the recording.
- **Safety stops:** stops and saves before the battery dies or the storage fills up, or after a time you choose.
- **Starts on a low battery too:** it records in pieces of about a minute, so very little can be lost, and stops at 2%. You can turn this off.
- **Silent notification** with Stop, Pause and Light buttons.
- **Discreet mode:** no vibration, and the notification and tile just say "QuickRecord".

**Evidence you can rely on**
- **Fingerprints:** a SHA-256 fingerprint of every file, taken the moment it's saved, before any other app can touch it. If even one byte changes later, the fingerprint no longer matches.
- **Chained pieces:** each piece records the fingerprint of the one before, and Verify reports any piece that is missing, changed or out of order.
- **Signed records:** each evidence record is signed with a key kept in the phone's secure hardware, so an edited record is noticed.
- **Evidence record:** a small file for each recording, with when it started and ended (in UTC and local time), where, which phone and system version, the settings used, pauses, and how it ended.
- **Verify:** checks any time that the files are unchanged and complete.
- **Export evidence:** the videos, their records and a list of fingerprints in one zip, ready to share or archive. Several recordings can go in one zip.
- **Untouched files:** recordings are never altered after they are sealed.

**Your recordings**
- **A list with thumbnails:** play, share, rename, verify, export or delete.
- **Select several:** press and hold to select, then export, verify, share or delete them together.
- **Delete old recordings** (off by default): deletes recordings by themselves after 7 days to a year. After you turn it on, nothing is deleted for about a day.
- **Location** (optional) is saved inside the video and its record.

**Quality you choose**
- **Video:** back or front camera, 720p, 1080p or 4K, 30 or 60 fps, three quality levels, H.264 or HEVC, and stabilization.
- **Good defaults:** every setting starts at a recommended value and explains what it does. "Reset settings" puts them all back.

## Install

1. Download the latest `QuickRecord-x.y.apk` from **[Releases](../../releases)**.
2. Open it on your phone and allow installing from that app if Android asks.
3. Open QuickRecord. The **Finish setting up** card walks you through it:
   - **Camera and microphone:** allow.
   - **Notifications:** allow.
   - **Quick Settings tile:** tap **Add**.
   - **Double-press power:** tap **Set up** (see below).
   - **Location** (optional).

QuickRecord reads the motion sensor only when a recording starts, so landscape videos are saved the right way up. On GrapheneOS, allow the **Sensors** permission for this.

## Double-press power

Android 16 lets double-press power open either the camera or the "wallet" app. QuickRecord registers as a wallet, so the gesture starts recording while your camera, and its lock-screen shortcut, stay as they are.

1. In QuickRecord: **Settings › Double-press power › Set**, to make QuickRecord your wallet app.
2. In Android's Settings: **System › Gestures › Double press power button › Wallet**.

Double-press again to stop. The phone stays locked.

Wait a second between start and stop: five quick presses call emergency SOS.

QuickRecord has no cards and never pays. Android only accepts a wallet that is also a "tap to pay" app, so QuickRecord declares an empty one (that's why it asks for NFC). Tap-to-pay won't work while QuickRecord is your wallet app. Needs Android 16 and a phone that offers the Wallet option.

## Volume buttons (optional)

Works only with the screen on, and needs Accessibility access. For a dark screen, use double-press power.

Android only lets an app notice the volume buttons through **Accessibility**. QuickRecord uses it for nothing else: it can't read your screen or what you type.

1. In QuickRecord: **Settings › Volume buttons › Open Accessibility settings**, then switch on **QuickRecord button shortcut**.
2. If Android says **"Restricted setting"** (normal for apps installed from a file):
   - Go to **App info › ⋮ › Allow restricted settings**.
   - Go back and switch the shortcut on.
3. Pick your gesture, and use **Try it** to check it's noticed. Nothing is recorded while that screen is open.

The gesture works whenever the screen is on, locked or unlocked, even while music plays. Android doesn't let apps see the volume buttons on a dark screen.

## Where your files are

| What | Folder |
|---|---|
| Videos | `Movies/QuickRecord/` |
| Sound-only recordings | `Recordings/QuickRecord/` |
| Evidence records | `Documents/QuickRecord/` |
| Exported evidence zips | `Download/QuickRecord/` |

Android only lets an app put video files in `Movies/`, so the evidence records are kept in `Documents/`. **Export evidence** puts them together. You can rename the folder in Settings.

File names look like `VID_20261125_220512_p01.mp4`: the date and time recording started, then the piece number.

### Dates and times

- **In the evidence record:** every time is in ISO 8601 format, to the millisecond, and given twice: in UTC (`2026-11-25T20:05:12.345Z`) and in the phone's local time with its offset (`2026-11-25T22:05:12.345+02:00`). The record also has the time zone and whether the phone's clock was set automatically.
- **Inside the video:** the creation time is the moment that piece began, in UTC, as the MP4 standard (ISO/IEC 14496-12) requires. Galleries sort by it. Android's recorder writes the end instead, so QuickRecord corrects it when it closes the piece, before the fingerprint is taken. Recordings made before version 4.0 show the end.
- **In file names:** the phone's local time when recording started.
- **In exports:** each file keeps its date, stored in UTC.

Recordings are never altered after they are fingerprinted.

### Checking the fingerprints yourself

Unzip an evidence export on a computer and run, in that folder:

```
sha256sum -c SHA256SUMS.txt              # Linux
shasum -a 256 -c SHA256SUMS.txt          # macOS
Get-FileHash <file> -Algorithm SHA256    # Windows PowerShell
```

Every file should say **OK**, and match the `sha256` values in its `REC_….json` record.

### Checking the signature of a record

Each record has a signature next to it (`REC_….json.sig`), and every export includes `SIGNING_CERTIFICATE.pem`. With OpenSSL:

```
openssl x509 -in SIGNING_CERTIFICATE.pem -pubkey -noout > key.pem
openssl dgst -sha256 -verify key.pem -signature REC_….json.sig REC_….json
```

**Verified OK** means the record, with every fingerprint in it, is exactly what was signed with that key. The key is made on the phone and can't be copied out of it. Uninstalling QuickRecord deletes the key; signatures already made can still be checked with the certificate. To be sure which phone signed, compare the certificate with one exported directly from that phone.

> QuickRecord helps show that a recording hasn't changed and when, where and with which phone it was made. Whether a court accepts a recording depends on the country and the case; this isn't legal advice.

## Privacy

- **No internet permission:** the app can't send anything anywhere.
- **Everything stays on your phone** until you share it.
- **Nothing is backed up or transferred** to other devices.
- **Permissions:** camera, microphone, notifications, location (optional), NFC (only so QuickRecord can be the "wallet" for double-press power; it never pays), the volume-button accessibility service (optional), media access (optional, only to show recordings made before a reinstall), and the Sensors permission on GrapheneOS (for landscape videos).

## Language

QuickRecord follows your phone's language, in English or Hebrew. To choose another one: **Settings › Help › Language**. The log, evidence records and exports are always in English, so they read the same for everyone.

The texts are in `app/src/main/res/values/` (English) and `values-iw/` (Hebrew).

## Problems and ideas

Open an issue: **[Report a problem](https://github.com/yair-654/quickrecord/issues)** (also under Settings › Help in the app).

The app keeps a log under **Settings › Help › Log**, which helps explain what went wrong. Tap **Copy** there to paste it into a report.

**Updates:** **Settings › Help › Check for updates** opens the latest release in your browser. The app itself never goes online.

## Building

Run the tests with `gradle :app:testDebugUnitTest`. Every push to `main` runs them and builds a signed release APK with GitHub Actions (Actions tab › latest run › **QuickRecord-apk**). Pushing a `v*` tag also creates a GitHub Release with the APK attached; without your signing key it stops instead.

Signing uses four repository secrets: `QR_KEYSTORE_BASE64`, `QR_KEYSTORE_PASSWORD`, `QR_KEY_ALIAS` and `QR_KEY_PASSWORD`.

Built with Kotlin and Jetpack Compose (Material 3). Requires Android 14 (API 34) or newer; targets API 37.

## License

Copyright (c) 2026 yair-654

QuickRecord is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version.

QuickRecord is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the [GNU General Public License](LICENSE) for more details.

## Credits

Icons: [Material Icons](https://fonts.google.com/icons) by Google, Apache License 2.0.
