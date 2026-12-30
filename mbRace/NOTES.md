# mbRace: developer notes

Tilt racing on paper. Package `com.markbolding.mbrace`. AGP 9.5.3 / Gradle 9.6.0. No permissions, no extra libraries, no images or recordings. OpenGL ES 3.0. Mark asked for "a racing game I control by tilting the phone" (2026-12-30); the pen, the page and the options below were Claude's picks for him to react to.

## Files
- `Track.kt`: a course from control points: evenly spaced centreline, racing line, speed for each point, and the daily track. No Android.
- `Game.kt`: cars, laps, rivals, knocks, ghost, and the ink. No Android, so it can be run on its own.
- `Scene.kt`: everything drawn, as lists of strokes and filled triangles.
- `RaceView.kt`: the `GLSurfaceView` and renderer: shaders, camera, frame loop. The game only moves on its drawing thread. `Board` is a copy for the words, made each frame.
- `Tilt.kt`: the gravity sensor to a steering value.
- `Scratch.kt`: the sound, written straight to an `AudioTrack`.
- `MainActivity.kt`: the look block, best laps on disk, and all the words.

## Tilt
The angle is how far the screen's right edge has dipped below its left, `asin` of one gravity component. That works upright, flat and between, where a wheel angle from `atan2` goes wild as the phone lies flat. Smoothing is 25 ms. While counting down (and after a pause) the angle becomes "straight ahead", limited to 20° off level. The activity locks its orientation during a race.

Full tilt asks for 1.3 times the grip at any speed, so the same tilt feels the same everywhere, and full lock slides a bit.

## Car
Forward and sideways speed in the car's frame, at least 120 steps a second. Sideways force is capped by the grip, braking takes a share of it, and a sliding car straightens itself (`ALIGN`). Metres and seconds throughout.

## Rivals
They use the same car, aim at a point ahead on the racing line, and brake to the track's `pace` times their skill. They ease off a little when ahead of you and push when behind (3.5% at most). With brakes "by itself" your car uses the same `pace` at 93%.

## Knocks
For bumping, a car is a line 3 m long and 1.2 m thick all round. The push lands where they touch, so it turns cars as well as shoving them, and `daze` weakens the steering and self-straightening for up to a second or the tyres would cancel the turn at once. Rivals ease off behind a car in their way. In the headless run a square hit at 14 m/s closing turned the front car 9°, a hit on the back corner 22° to 40°. Mark asked for this, and for signs that fall, on 2026-12-30.

Signs belong to `Track`, their fallen state to `Game` (`Post`), and each is drawn on its own so it can lean.

## Drawing
- A stroke is an instanced quad with a width in metres, widened in screen space. Below a hair's width it fades instead of thinning, so nothing shimmers. Far things fade into the paper.
- Flat things are drawn in order with no depth test, like ink on paper. Trees and cars come after, filled with paper colour so they hide what's behind.
- Colours are palette numbers looked up in the shader, so changing theme costs nothing.
- The camera has two ends, over the page and behind the car, and `dive` moves between them.
- Red is only you.

## Checking it
- `adb shell am start -S -n com.markbolding.mbrace/.MainActivity --ez demo true` makes your car drive itself, for screenshots.
- `adb logcat -s mbRace` prints frame rate, tilt and speed every 5 seconds.
- On the emulator, `adb emu sensor set acceleration 9.8:0:0` holds the phone on its side; `9.2:3.4:0` turns it 20° right.
- `Track.kt` and `Game.kt` compile with plain Kotlin. In a headless run (2026-12-30) a simulated steady hand came 1st against easy, about 2nd or 3rd against fair and 3rd or 4th against hard, and eight daily tracks in a row were drivable.

## Ideas
- Share the finished page as a picture.
- More pens, a wet road (ink that runs), hills.
- Two phones racing. That needs a network, so ask Mark first.
