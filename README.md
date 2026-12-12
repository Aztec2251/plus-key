# PlusKey

**Make the OnePlus Plus Key (and every other button) do whatever you want — plus automations, battery tools and refresh-rate control, all without root.**

Built for the OnePlus 15 on ColorOS / OxygenOS 16. Most features work on any recent Android phone; the Plus Key, charging and refresh-rate parts are OnePlus-specific.

**[⬇ Download the latest APK](https://github.com/Aztec2251/plus-key/releases/latest/download/PlusKey.apk)** · [Website](https://aztec2251.github.io/plus-key/) · [All releases](https://github.com/Aztec2251/plus-key/releases)

---

## What it does

### Buttons
- **Remap the Plus Key and any other button** — single, double, triple press, hold, and press-then-hold.
- **Morse-style press patterns** (e.g. short-short-long) on any key.
- **Rules** per app, or only with the screen off / on the lock screen / unlocked.
- **Replace or add to** a button's normal action. Power button supported (keeps turning the screen off).
- **Emergency off:** hold power for 10 seconds and every remap switches off.
- **Liquid-glass quick menu** that pops up from the Plus Key, with live toggles — per app if you like.
- **Ringer cycle** with a ColorOS-style popup that grows out of the button.

### Automation
- **Flows:** Automate-style automations — triggers (*When*), checks (*Only if*) and actions (*Do*), with If/Repeat/Wait and `{variables}`.
- **Toggles:** your own shell-command switches and option cyclers, each with an optional Quick Settings tile.
- **Status bar icons by connection:** pick which icons show depending on Wi-Fi and Bluetooth.
- **Terminal** that runs commands as the ADB shell user, with saved scripts and a logcat viewer.
- Home screen widget, custom haptics, automatic backups.

### Battery
- **Battery dashboard** — accurate per-charge sessions, screen-on/off drain, per-app usage, health.
- **Eco mode** — everything Android's battery saver does (forced deep sleep after as little as 15 s, background limits, location off, Data Saver…), piece by piece, without the slowdown.
- **Paced overnight charging** — switches bypass charging on and off so the battery reaches 100% exactly when your alarm rings. Learns your phone's charging speed.
- Bypass charging at the charge limit, full charge before alarms.

### Display
- **Refresh rate per app**, a separate rate for system UI, and Gaming mode.
- **60 Hz while a video plays** — and for Reels / video feeds — back to full speed while you scroll.

## Install

1. Install **[Shizuku](https://shizuku.rikka.app/)** and start it (via Wireless debugging — Shizuku's own guide walks you through it).
2. Download **[PlusKey.apk](https://github.com/Aztec2251/plus-key/releases/latest/download/PlusKey.apk)** and install it (allow installing from your browser if asked).
3. Open PlusKey and tap **Grant** on the Shizuku row.
4. Tap **Set up everything with Shizuku** — it turns on the accessibility and notification access it needs.
5. Tap **Detect Plus Key** and press the Plus Key once.

Shizuku has to be started again after each reboot (or set it to start on boot if your phone allows it).

## Good to know
- No root needed. No accounts, no tracking — everything stays on your phone.
- **Updates:** when you open the app it asks GitHub whether there's a newer release (nothing about you is sent). A pop-up
  sums up what's new, and you choose **Update now**, **Remind me later** or **Don't show again** for that version.
  Turn checking off any time in Settings → Updates.
- PlusKey changes system settings through Shizuku. Everything it changes (Eco mode, charging, status bar) is put back when you turn the feature off — but it's a hobby project, so use it at your own risk.
- Not affiliated with OnePlus.

## Contributing
The code is public so you can see how it works, but it isn't open source: all rights are reserved. You're welcome to download and use the app. Suggestions and pull requests are welcome.
The `claude/watch-companion` branch has an unfinished Wear OS companion app that doesn't work yet, if you fancy getting it going.

## Build it yourself
Needs Android SDK 36 and JDK 17+.

```
./gradlew assembleRelease          # app/build/outputs/apk/release/app-release.apk
./gradlew testReleaseUnitTest      # tests
```
Builds of your own are signed with your debug key, so they won't install over the released app (uninstall it first).
