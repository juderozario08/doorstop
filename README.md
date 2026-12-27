# Doorstop

Doorstop is an Android app that slows you down before you open the apps you reach for on impulse. You choose the apps. When one opens, a gate appears first, and it can make you wait, ask for one of a limited number of passes, or stay shut.

Out of the box it only gates apps at home and leaves them alone everywhere else. It stays asleep until one of your chosen apps opens, and everything it stores stays on your phone. There is no account, no server and no tracking, and it has no internet permission.

## Build it

You need two things:

| | Windows | macOS | Linux |
|---|---|---|---|
| **JDK 21** (17 or newer works) | `winget install EclipseAdoptium.Temurin.21.JDK` | `brew install --cask temurin@21` | `sudo apt install openjdk-21-jdk` |
| **GNU Make** | `winget install ezwinports.make` | `xcode-select --install` | `sudo apt install make` |

Open a new terminal in this folder and run:

```
make
```

The signed APK is written to `dist/doorstop.apk`.

The first build needs an internet connection and takes a few minutes. If there is no Android SDK on the computer, the build installs one in the usual place and asks you to accept Google's licenses. Later builds are much faster.

| Command | What it does |
|---|---|
| `make` or `make release` | Builds the optimized, signed APK. Use this one day to day |
| `make debug` | Builds an unoptimized, debuggable APK at `dist/doorstop-debug.apk` |
| `make install` | Builds release, then installs it on a phone connected over USB with USB debugging on |
| `make install-debug` | Does the same with the debug build |
| `make test` | Runs the rule tests |
| `make clean` | Deletes build output and keeps your signing key |

The debug build is called **Doorstop Debug** and installs next to the release app with its own settings. It is larger and slower, so use the release build to judge battery use. Turn on the gate in only one of them at a time if they cover the same apps.

### Your signing key

The first build creates a private key in `signing/`. Android only installs an update over an existing app if both were signed with the same key.

- Back up the `signing/` folder somewhere private.
- To build on another computer, copy the folder there first.
- Do not share or commit it. Git already ignores it.

If you lose the key, uninstall Doorstop before installing a new build. That erases its settings.

## Install it

1. Copy `dist/doorstop.apk` to your phone and open it, or run `make install`. Android may ask you to allow installs from that source.
2. Open Doorstop and follow the cards at the top:
   - **Turn on the gate** in Accessibility settings.
   - **Allow precise location**, so Doorstop can tell when you are home.
   - **Set your home** while you are there.
   - **Keep the gate running** by setting battery usage to Unrestricted.
3. Tap **Add an app** and pick any app you like.

If Android says the accessibility setting is restricted, open Doorstop's App info page, open the menu in the top corner, and choose **Allow restricted settings**. Then try again.

Doorstop needs Android 8.0 or newer. Telling home from elsewhere also needs Google Play services.

## How it works

Each app has one rule for home and one for everywhere else:

| Rule | What happens |
|---|---|
| **Blocked** | The app opens only with a pass |
| **Wait** | A countdown runs, and then you can open the app for a set time |
| **No limit** | The app opens normally |

By default, apps are gated only at home and open normally everywhere else. Presets fill in sensible values, and you can change every one of them for each app.

- **Waits** keep running if you leave the gate. Once a wait ends, you have 10 minutes to open the app. Restarting the phone resets it.
- **Passes** skip the gate for a few minutes. Set how many you get per day or month, and give an app its own passes or let several apps share them. Unused passes do not carry over.
- **Time limits** end on schedule. If the app is still open, the gate comes back.
- **Tracking peeks** are optional. For 90 minutes after an unlock ends, they let you check something in the app for 2 minutes at a time.

### Changing your mind

Stricter changes apply right away. Looser ones, including removing an app or moving your home, take 24 hours and can be cancelled until then.

### Home

Home is one saved point with a radius, 150 meters by default. If location is off or not allowed, Doorstop uses the home rule, so turning it off does not get around the gate. The gate tells you when that happens and how to fix it. If your location is on but cannot be found, turn on Location Accuracy in your phone's location settings. Until you save a home, nowhere counts as home. The history records only "home" or "elsewhere", never coordinates.

### What it cannot do

Doorstop adds friction. It is not a lock, and you can always turn it off or uninstall it. It does not cover websites in a browser. A few apps are left out of the picker because gating them could lock you out of your phone: the home screen, Settings and the default phone app.

## Battery

Doorstop does nothing until a gated app opens:

- Android filters events, so other apps never wake it.
- Countdowns are calculated from a start time and only drawn while you are looking at them.
- Location is looked up only when a gate is on screen and the home and elsewhere rules differ.
- There are no background jobs, alarms, wake locks, geofences or network calls.

The goal is under 1% of battery a day. To check it on your phone:

1. Run `adb shell dumpsys batterystats --reset`.
2. Unplug the phone and use it normally for a day.
3. Look at Doorstop under Settings > Battery, or run `adb shell dumpsys batterystats app.doorstop`.

## Code

| Path | Contents |
|---|---|
| `app/src/main/java/app/doorstop/core` | The rules, in plain Kotlin with no Android code |
| `app/src/main/java/app/doorstop/data` | In-memory state, the Room database and location |
| `app/src/main/java/app/doorstop/ui` | The gate and the settings screens |
| `app/src/main/java/app/doorstop/GateAccessibilityService.kt` | Notices gated apps and ends unlocks on time |
| `app/src/test` | Tests for the rules |
| `tools/Build.java` | What `make` runs, the same on every system |
