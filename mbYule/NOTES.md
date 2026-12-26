# mbYule: developer notes

A live yule log. Package `com.markbolding.mbyule`. AGP 9.5.3 / Gradle 9.6.0. No permissions, no extra libraries, no recordings or images. OpenGL ES 3.0, fragment shaders only (no compute, unlike mbSand).

## Files
- `Shaders.kt`: all GLSL.
- `FireView.kt`: a `GLSurfaceView` that is also its renderer: tuning constants, frame pacing, touch, burn-down, the passes, sparks.
- `Crackle.kt`: the sound, written straight to an `AudioTrack`.
- `MainActivity.kt`: the look block (dark palette only), full screen, keep awake, thermal listener, the words.

## World units
The short side of the screen is 1, x from the middle, y up from the hearth floor. `uBase` is how far the floor sits above the bottom edge, more on an upright screen. One scene serves both ways up.

## The flames
A 2D gas simulation. Air on a grid of 128 cells along the short side, temperature and unburnt gas on one of 300. Two steps of 1/60 s a frame:
1. `VEL_FS`: advect, buoyancy, chimney draught, pull towards the middle, vorticity confinement, random flicker, the finger.
2. `DIV_FS`, `PRES_FS`, `GRAD_FS`: pressure projection. Each pressure pass does two Jacobi steps, 10 passes in all.
3. `DYE_FS`: advect with a Catmull-Rom lookup, burn gas into heat, cool (fast when hot, faster higher up, which makes the tips), and seep new gas from the wood in wandering patches.

Things that mattered:
- **Open sides.** With closed sides and floor a wide fire can't draw in air, so it sits there.
- **Draught.** Hot gas rising into still air mushrooms. Air already moving up keeps the flames tall.
- **Soft sources.** Gas crosses the source band in two or three steps. A sharp band leaves each step as a stripe or a saw tooth in the flame, so the band and the easing are both soft.
- Strong `SWIRL` also gives saw-tooth edges. `uSwell` (expansion) and `uSolid` are there but unused, 0 and 1.

## The logs and hearth
`STILL_FS` ray marches the logs, coals and bricks into two textures (colour and openness; normal, glow and depth). It's slow, so it's drawn in 48 strips over many frames into a spare pair, then faded in, each time the logs have burnt another 2%. `COMPOSE_FS` lights it from the flames, blurred at two sizes and looked up a little way along each surface normal. The depth lets flames pass in front of and behind logs; a second fire with its own gas (the other two channels of the flame texture, moved by the same air) burns behind. It was first a mirrored copy, and Mark spotted the symmetry.

## Burning down
`burnt` runs 0 (fresh) to 1 (embers) over the chosen time, and on to 1.2 while the embers dim. Keep burning holds the look at 0.35. The screen may sleep after 1.1. It isn't saved: a restart is a fresh log.

## Sound
A filtered-noise roar that breathes, random crackles in flurries, pops and knocks. Each crackle is a burst of noise through a ringing filter. The renderer decides when a pop happens, so sparks and sound agree. It doesn't take audio focus, on purpose, so music keeps playing.

## Heat
30 frames a second, 900 pixels on the short side scaled up by the display. Thermal status moderate drops it to 20, severe to 15, with longer steps. `adb logcat -s mbYule` prints speed, heat and burn every 5 seconds. Pixel 6 Pro, 2026-12-25: a steady 30 fps both ways up. The frame CPU time it prints includes waiting on the driver.

## Style
A fire needs colour and darkness, so there's no light theme. The paper-and-ink look is kept for the words: serif, underlined pickers, the dark palette, red only for "add a log".

## Ideas
- A screen saver (`DreamService`) that lights the fire when the phone charges.
- Dropping the new log in where you can see it.
