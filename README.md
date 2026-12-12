> [!WARNING]
> **This branch is broken and doesn't work.** It's an unfinished experiment: a Wear OS companion that lets a watch
> trigger PlusKey actions. It was removed from the app and left here as-is. **Don't install anything from this branch.**
> The working app is on [`main`](https://github.com/Aztec2251/plus-key) — download it from
> [Releases](https://github.com/Aztec2251/plus-key/releases/latest).
>
> If you'd like to try getting it working, go for it — it's MIT licensed like the rest of PlusKey, and pull requests are welcome.
> This branch's app also isn't signed with the release key, so it won't install over the released app.

# PlusKey

Button remapper for the OnePlus 15, built around the Plus Key. Uses Shizuku for raw key access and setup.

## Install & set up
1. Install Shizuku and start it (wireless debugging).
2. Install `PlusKey.apk`, open it, tap **Grant** on the Shizuku row.
3. Tap **Set up everything with Shizuku**. This turns on accessibility and media access for you.
4. Tap **Detect Plus Key** and press the Plus Key once. The defaults are applied automatically.

## Plus Key defaults
| Press  | Action |
|--------|--------|
| Single | Smart play/pause: pause if playing, else resume the last player, else cold-start Spotify |
| Double | Spotify play/pause: always Spotify, ignoring other players |
| Triple | Camera |
| Hold   | Flashlight |

Each row can be changed from a dropdown. Multi-press window and hold time can be adjusted for each button.

## Pages
- **Toggles**: shell-command switches, option cyclers (e.g. charge limit) and one-tap buttons, each with an optional Quick Settings tile. Switches can have a separate icon for when they're off.
- **Flows**: Automate-style automations. Each one has triggers (*When*), optional checks (*Only if*) and blocks (*Do*). Blocks come in 14 categories, and If, Repeat, Wait until and parallel branches can be nested. Text fields accept `{variables}`. Run a flow by hand, from the Plus Key (*Run a flow*), or from a toggle with `@flow Name`.
  Flows can have folders, their own Quick Settings tile or home-screen shortcut, and a history of recent runs. Each block has a **Test this block** button.
- **Plus Key**: single, double, triple, hold and press-then-hold. Rules can apply only in one app and/or only with the screen off, on the lock screen or unlocked. Includes a liquid-glass quick menu popup that bends the screen behind it at its edges (grid or list, app icons, live toggle states, up to 12 items). Every press can have its own vibration (a style or a custom pattern), and there are ringer actions (cycle, sound, vibrate, silent).
- **Terminal**: type or paste shell commands and run them through Shizuku as the ADB shell user. Each result has a Copy button above it, which copies the command, its output and the exit code. Recent commands are remembered, favorites can be starred, and there's a library of handy read-only commands. Text size, line wrap and saving the output to a file are under Options. A command can be stopped or given a time limit.
- **More** (the round button next to the bar): **Look** (accent color, colored background lights or your own picture with darken and blur, panel darkness), **Settings** (vibration, flashlight brightness, turning wireless debugging off once Shizuku runs, music app, lock-screen player apps), **Battery** (full charge before alarms, bypass charging at the charge limit, idle battery saver, and limits per app: block wakelocks and background work per app, one by one or in bulk: selected apps, all except selected, or all), **Backup** and **Tools** (button tester, screen capture).

## Rebuild
`./gradlew assembleRelease` (needs Android SDK 36, JDK 17+). Tests: `./gradlew testReleaseUnitTest`. Output: `app/build/outputs/apk/release/app-release.apk`.
