# Hearthstone

Android app for controlling a Proflame Connect gas fireplace over your home WiFi.
It talks directly to the fireplace's Proflame WiFi module, so there's no cloud account to set up.

## Features

- **Controls:** power, thermostat with a target temperature, flame, fan and light levels (0–6),
  split flow, auxiliary output and continuous pilot.
- **Room temperature:** read from the handheld remote, with how long ago it last updated.
- **Toasty:** a flame-spirit mascot who reacts to the fire.
- **Home screen widget:** on/off, split flow, and −/+ for flame, fan and light.
- **Thermostat safety:** in thermostat mode, if the burner runs 15 minutes with no new room reading
  from the remote, the app turns the fireplace off and tells you why.
- **Remote takeover:** when the fireplace was turned on with the handheld remote, the remote overrides
  the app. The app says so and pauses its controls until the remote turns the fire off.
- **Settings:** theme (System, Light, Dark, wallpaper colors), °F or °C, tile order and visibility,
  and the module's IP address, with a network scan to find it.

## Requirements

- Android 8.0 or newer.
- A fireplace with a Proflame Connect WiFi module on the same network as the phone.

## Setup

1. Build and install the app (below).
2. Open **Settings**. The app searches your WiFi for the fireplace and fills in its address.
   You can also tap **Find fireplace** or type the address yourself.
3. Allow notifications if you want thermostat safety alerts.

## Build

Open the project in Android Studio, or run:

```sh
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Based on the protocol work in [homebridge-proflame](https://npmjs.com/package/homebridge-proflame).

## License

MIT. See [LICENSE](LICENSE).
