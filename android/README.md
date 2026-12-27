# TV OS

A calm, ad-free home screen for Android TV, Google TV and Fire TV, with a browser edition for everything else. A modified fork of
[Lucerra Launcher](https://github.com/itsrajarshi/lucerra-launcher) by itsrajarshi. GPL-3.0.

Two looks in one app, chosen at the first start and switched in TV OS settings:

- **The lake**: a mountain lake whose light follows the time of day (dawn, day, dusk, night). The clock is made of liquid glass and
  stands behind the mountains. The weather (grey day, rain, fog, snow) shows in the scenery.
- **The photo**: one picture that stays, with the time in the pill at the top right. Your own photo works too (below).

Both have the endless dock of apps, one kind of glass for everything, a weather page, a screensaver Home turns into, a greeting and a
goodbye, sounds, and voice controls of their own.

## Building

JDK 17, the Android SDK (platform 35, build-tools 35 or newer) and this folder:

    ./gradlew assembleRelease        (Windows: gradlew.bat assembleRelease)

The app is `app/build/outputs/apk/release/app-release.apk`. Beside it, `baselineProfiles/0/app-release.dm` tells Android what to
compile: installed together (`adb install-multiple -r x.apk x.dm`, the same name for both), a home app that isn't from a store runs
compiled at once instead of some nights later. Without a key in `~/.tvos-signing` the build is signed with your own debug key.

The browser edition is plain JavaScript with no build step, in `../web`; `../tv-packages/pack.py` makes the LG and Samsung packages from it.

## How it is put together

| File | What it does |
|---|---|
| `MainActivity.kt` | Home: the dock, the pills, the menus, the greeting and goodbye, the screensaver's coming and going |
| `Look.kt` | the two looks (and a photo of your own) |
| `Onboarding.kt` | the welcome: look, name, home screen, the remote's helper, a short tour |
| `HomeApp.kt` | becoming the TV's home screen, from the TV itself |
| `Glass.kt`, `GlassFrame.kt`, `Backdrop.kt` | the liquid glass: worked out once per place and background, pixel by pixel, on the processor; then it is only a picture |
| `SceneClock.kt` | the clock behind the mountains, and in the screensaver |
| `LiveBackground.kt` | the scenery on the TV's video plane, so it is sharp in 4K on boxes that draw their interface in 1080p |
| `Carousel.kt`, `TileArt.kt` | the endless dock and its app pictures |
| `Weather.kt`, `WeatherPage.kt`, `Sky.kt` | the forecast (open-meteo.com), its page, and the weather in the scenery |
| `Voice.kt`, `VoicePanel.kt`, `Commands.kt` | the voice controls: open apps, search YouTube, weather, volume, turn off |
| `PowerService.kt` | an accessibility service for the remote's buttons and for sleep; it receives no events and cannot read the screen |
| `Bridge.kt` | how the two processes talk: Home, and the small one the remote's buttons go through |
| `BoxShell.kt` | Restart (an app, or the whole box) over the TV's own network debugging, only if that is on and you allow it |

Everything is laid out on 960 x 540 dp whatever the screen's resolution. Movement is only ever transforms and opacity.

## A photo of your own

Any picture, 1920 x 1080 or larger, as `background.jpg` in the app's folder on the TV:

    adb push photo.jpg /sdcard/Android/data/dev.tvos.launcher/files/background.jpg

`profile.jpg` in the same folder becomes the round picture in the pill.

## The scenery

`app/src/main/assets/scene` comes from two pictures of Couch TV (MIT; the scenes were made with an AI model from text and may be
used freely) and the font Antonio (OFL). `tools/make-sounds.ps1` makes the sounds.

## What goes online

Only the weather: open-meteo.com with a place rounded to about a kilometer, and ipinfo.io once a month for the city if none was
typed. Speech is written down by the TV's own speech service, only after you ask for the voice controls. No accounts, no tracking.

## Testing without a remote

    adb shell am start -n dev.tvos.launcher/.MainActivity --es look dusk --es weather rain    a time of day and weather to look at
    adb shell am start -n dev.tvos.launcher/.MainActivity --es say "open\ netflix"            as if it had been said
    adb shell am start -n dev.tvos.launcher/.MainActivity --ez ambient true                   the screensaver
