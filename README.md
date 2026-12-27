# Theremin

A touch theremin for Android: Kotlin, Jetpack Compose, Material 3. The whole screen is the instrument. Left to right is pitch, bottom to top is volume. No ads, no network, no analytics.

## Playing

- **Each finger plays its own note**, up to 8 at once. Lift a finger and its note fades out over about 120 ms.
- **Hold** keeps lifted notes sounding while your other fingers keep playing. Held notes show a ring. Touch one to pick it up and move it, and when you lift it stays held. A quick tap on a held note stops just that note. Turning Hold off stops them all.
- **LOOP** (under HOLD) records what you play:
  - Tap it to start recording, then tap again to close the loop. It plays back straight away.
  - While it plays, tap again to overdub a layer, and tap once more to stop overdubbing.
  - STOP/PLAY pauses and resumes. UNDO removes the last overdub. CLEAR wipes the loop and needs a second tap.
  - Loops can be up to 60 s. Leaving the app pauses the loop, and it's still there when you come back.
- **Extra fingers → Vibrato** (in Sound settings) switches to one note at a time, where a second finger sets vibrato depth (higher is deeper, up to 50 cents).
- **Settings** (the slider icon) opens one sheet with Sound, Pitch, Display, Theme and Presets.

## Layout

- `audio/`: `Dsp.kt` (oscillator, smoothers, room, echo, limiter), `Synth.kt` (the voice), `Pitch.kt` (scales, snapping, note names) and `ThereminEngine.kt` (AudioTrack thread and audio focus). Everything except the engine is pure Kotlin, so it's tested on the JVM.
- `settings/`: the settings model, presets, and the DataStore repository. Everything is saved as one JSON document.
- `theme/`: colors, IBM Plex Mono, and `LauncherAccent` (reads Themed Launcher's accent).
- `ui/`: the play screen, the settings sheet, shared components, and the ViewModel.

## Sound engine

- Up to 8 voices, each with its own oscillator and smoothers. They share the vibrato LFO, the tails and the limiter. The mix is scaled by 1/√(notes), smoothed, so chords stay about as loud as single notes.
- AudioTrack: `MODE_STREAM`, `PERFORMANCE_MODE_LOW_LATENCY`, mono float, at the device's native rate (48 kHz on Samsung). It runs on its own `URGENT_AUDIO` thread and writes the device's native burst size (192 frames = 4 ms on the S20). The buffer starts at two bursts and grows by one burst each time the device reports an underrun.
- **No clicks.** The phase accumulator never resets. Pitch is smoothed in the log domain (4 ms minimum, or the glide time). Loudness, vibrato, ducking and tail levels each have their own one-pole smoother. Waveform changes crossfade over 25 ms. Note starts ramp in over 6 ms.
- **Waveforms:** Sine, Soft Triangle (a triangle with its corners rounded), Warm (sine plus a little 2nd and 3rd harmonic), and Soft Saw (PolyBLEP band-limited, lightly low-passed).
- **Snapping:** between two scale notes the pitch follows a curve that flattens around each note as snap strength rises. At 0% it's a straight line, at 100% it's a hard step, and in between it still bends through smoothly.
- **Auto vibrato** fades in over about 350 ms after a note starts, like a player settling in.
- **Tails:** Room is 4 combs and 2 allpasses. Echo is a 330 ms delay with a darkening feedback loop.
- **Output** goes through a peak limiter and then a soft clip.
- **Looper** (`Looper.kt`): records the live output, tails included, into a 60 s buffer and adds its playback before the limiter. The loop point crossfades the 20 ms of live sound after the loop's end into its start, so it's seamless. Stop, play, overdub and clear all fade over a few ms. The last overdub is kept as its own layer for Undo, which is applied in 32k-sample chunks ahead of the playhead so it never stalls the audio thread. The buffers (about 23 MB) are allocated the first time LOOP is pressed, not on launch.
- **Idle:** after 20 s of silence the track pauses, and the next touch wakes it.
- **Audio focus** is requested on the first note, not on launch, so opening the app doesn't stop your music. Other audio ducks the theremin to 25%. A call mutes it. A permanent focus loss releases the note and turns Hold off. Going to the background stops the engine. Rotating the phone doesn't.

AudioTrack gets the phone's fast mixer path. If you ever hear lag, the next step would be Oboe (C++/NDK). The engine sits behind the small `Instrument` interface, so that would be a drop-in swap.

## Build and run

Use JDK 21 (for example `~/.jdks/jbr-21.0.11`).

From **Android Studio**: open this folder. Then go to Settings → Build Tools → Gradle and set Gradle JDK to JBR 21. Pick your Galaxy in the device dropdown (USB, or Wi-Fi via "Pair Devices Using Wi-Fi") and press Run.

From the command line:

```bash
./gradlew testDebugUnitTest          # DSP, pitch, settings and Compose UI tests (Robolectric, no device needed)
./gradlew assembleRelease            # signed APK in app/build/outputs/apk/release/
./gradlew testDebugUnitTest -Pscreenshots --tests "*ScreenshotTest*"   # PNGs in app/build/screenshots/
adb install -r app/build/outputs/apk/release/app-release.apk
```

Release builds are signed with `release.jks`, using the passwords in `keystore.properties`. Both files are gitignored, so **back them up**. Without them you can never ship an update to this app. Debug builds use `~/.android/laptop-debug.keystore` when that file exists.

## Design

- **Font:** IBM Plex Mono (Regular, Medium, SemiBold) in `res/font`, under the SIL Open Font License (see `licenses/`). The fonts are looked up by name, so if they're removed the app falls back to the system monospace.
- **Colors:** light mode is `#FCFBF4` with black text. Dark mode is `#121210` with `#EDEBE3` text and `#1C1C19` cards. The default accent is `#051436`, plus 11 more to pick from. In dark mode, a very dark accent is lifted toward the text color until it's readable.
- **Match launcher accent** reads `content://com.themedlauncher.accent` (Themed Launcher's exported provider, column `accent`). It updates live through a ContentObserver and re-reads on every resume. If the launcher isn't there, the picked accent is used.
