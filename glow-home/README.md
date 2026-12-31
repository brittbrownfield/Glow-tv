# Glow Home

An ad-free home screen for Google TV / Android TV (built and tested on an onn 4K Plus and a
Chromecast with Google TV). Plain Java, no AndroidX or other libraries.

## Features

- **Home screen**: full-screen seasonal and night photos (Unsplash, Wikimedia Commons, Bing) with a
  slow cross-fade, frosted-glass pills (Home, All apps, weather │ clock, Settings) and a "Your apps"
  row of 16:9 cards with a breathing glow in each app's colour.
- **Weather**: current conditions and a forecast drop-down (Open-Meteo), animated weather effects,
  automatic night mode.
- **All apps** drawer and a **Trending Now** page (TMDB trending titles on your installed streaming
  apps; Rotten Tomatoes / audience scores from OMDb). Design spec: `../design/trending-page/SPEC.md`.
- **Screensaver** (`GlowDream`): the same photos with a large clock, date and weather.
- **Football scores** (ESPN's public scoreboard): a live-score pill on the home screen with a stats
  drop-down, and a "Your teams" panel on the screensaver. Teams are set in `Sports.java`.
- **Home button helper** (`HomeKeyService`, an accessibility service) so the remote's Home button
  opens Glow Home instead of the stock launcher.
- Optional: an **Xbox tile** that switches an LG webOS TV's HDMI input (`LgTv.java`) and sets
  Govee sync-box lights (`Govee.java`).

## Build

Requires JDK 17, Gradle 8.x and the Android SDK (compileSdk 34). Create `local.properties` with
`sdk.dir=/path/to/Android/sdk`, then:

```bash
gradle assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Setup

No API keys live in this code. Each TV stores its own keys and settings, sent once from a computer:

```bash
adb shell am start -n com.glowhome.tv/.MainActivity --es unsplash_key KEY
adb shell am start -n com.glowhome.tv/.MainActivity --es tmdb_key KEY --es omdb_key KEY
adb shell am start -n com.glowhome.tv/.MainActivity --es wx_lat 32.78 --es wx_lon -96.80 --es wx_label "City"
```

Optional extras: `night on|off|auto`, `trending on|off`, `lg_host IP` / `lg_pair 1`, `govee_key KEY`.

Then turn on **Settings → System → Accessibility → Glow Home – Home button** on the TV, and pick
Glow Home as the screensaver.
