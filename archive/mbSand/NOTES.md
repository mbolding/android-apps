# mbSand: developer notes

**Archived 2026-12-25** at Mark's request: kept here whole, left out of `tools/build.sh` and `tools/make_icons.py` unless named. It still builds with `tools/build.sh archive/mbSand`.

A sand, water and mercury toy. Package `com.markbolding.mbsand`. AGP 9.5.3 / Gradle 9.6.0. No permissions, no extra libraries, all physics written here. Needs OpenGL ES 3.1 (compute shaders), which every recent phone has.

## Files
- `SandView.kt`: a `GLSurfaceView` (EGL ES 3, context kept on pause) that is also its renderer. Runs the simulation and the drawing on the GL thread; the UI thread only records touches. Holds the tuning constants, touch handling, ink, pour, kill, compaction and save/load.
- `Shaders.kt`: all GLSL. The compute passes (P2G, grid, cohesion, G2P, kill) and the drawing (splat, compose).
- `MainActivity.kt`: the look block, the accelerometer, and the Compose chrome (material picker, tools, tilt, drop, clear, theme).

## The simulation: MLS-MPM
Moving least squares material point method (Hu et al. 2018, the Taichi `mpm88` layout), with APIC velocities. The first version was a falling-sand cellular automaton; Mark asked for nicer physics on 2026-12-12 and this replaced it.

- **Box units:** the box is 1 wide and `hd` tall, y down. Grid `GW` = 72 cells across, height to match. Quadratic B-spline weights over 3 x 3 nodes.
- **Particles:** up to 40,000, 16 floats each in one SSBO: position, velocity, affine matrix C, deformation gradient F (sand), J (liquids), material, shade.
- **Each substep:** P2G (particles scatter mass and momentum to the grid with fixed-point `atomicAdd`, scale 2^20, since GLES has no float atomics), grid update (momentum to velocity, gravity, fingers, ink, walls), cohesion (mercury only), G2P (gather velocity and C, move particles, update F or J). Substep length is at most 0.4 ms and at most 40 a frame; about 39 substeps at 60 Hz.
- **Sand:** Hencky (log strain) elasticity with Drucker-Prager plasticity (Klár et al. 2016), via a closed-form 2 x 2 SVD. Friction angle 50° in the model gives piles of about 30°, MPM spreads a bit. Pulling apart resets F, so dry sand has no cohesion. Walls apply Coulomb friction in proportion to the sand share of a node so heaps grip the floor.
- **Water:** weakly compressible, pressure `KW (J - 1)`. J is clamped to [0.6, 1.0], so it never pulls (no tension), which makes it splash apart.
- **Mercury:** density 3, the same equation of state with a stiffer K, J allowed up to 1.05. Surface tension is a grid pass after the grid update: each node with mercury gets a velocity kick of `COH_M` times its mercury share times the gradient of grid mercury mass (central differences). It has to live on the grid: an earlier try that added the force to particle velocity in G2P hid the squeeze from J, so the pressure never pushed back and mercury collapsed into tiny dense dots.
- **Fingers:** moving discs (radius 0.045 box widths) in the grid update. Relative velocity into the disc is removed and nodes inside are pushed out, so material is shoved and carried along. A new finger grows to full size over 0.25 s: one that appeared at full size inside water squashed it and set off a splash that sprayed water over the whole box. Finger speed is capped at 4 box widths a second.
- **Friction with the glass:** the part of gravity pressing into the screen (the phone lying flat) gives Coulomb friction in the grid update, 0.3 for liquids up to 0.7 for sand. Without it a push on a flat phone flung everything round the box forever, since nothing pulls it down. With tilt off there's none.
- **Ink:** a mask texture at 4 texels per grid cell, drawn by `paintInk`. Grid nodes near ink are marked solid (velocity zero). Particles that end up inside ink are nudged "up" against gravity.
- **Tilt:** accelerometer smoothed, x and y become gravity in the screen plane, with a small dead zone so a phone flat on a table doesn't drift.
- **Conservation:** material only changes by pour, drop, erase (the kill pass, counted with atomic counters) and clear. The log line prints the totals of each material every 3 seconds.
- **Saving:** on pause the particles are read back and written to `files/mpm.bin` (version 2). The older `sand.bin` from the automaton is ignored.

## Drawing
- Particles are splatted as points into a half-resolution RGBA8 texture, additive: R sand, G water, B mercury.
- A full-screen compose pass turns that into colour: sand with hashed grains (darker where wet), water blue with lighter edges, mercury as chrome with a normal from the density gradient and a specular highlight. Ink drawn on top. The density texture's rows are bottom-up, so the compose shader flips v.

## Speed (2026-12-13, Pixel 6 Pro, Smooth Display off, so 60 Hz)
- 60 fps with 7,500 particles (the starting scene) at about 39 substeps a frame and 15 ms of CPU a frame, mostly the driver.
- `adb logcat -s mbSand` prints frames a second, substeps, CPU time, particle count and the amount of each material.

## Ideas
- Two-way sand and water coupling (sand soaking up water, mud).
- Lower sand friction under water.
- Run at 120 Hz with fewer substeps per frame.
- More materials: oil that floats on water, jelly, snow.
