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

## Rebuild
`./gradlew assembleRelease` (needs Android SDK 36, JDK 17+). Output: `app/build/outputs/apk/release/app-release.apk`.
