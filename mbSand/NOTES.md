# mbSand: developer notes

A falling-sand toy. Package `com.markbolding.mbsand`. AGP 9.5.3 / Gradle 9.6.0. No permissions, no extra libraries, all physics written here.

## Files
- `Sim.kt`: the simulation and the pixel renderer. A grid of one byte per cell (`EMPTY`, `SAND`, `WATER`, `MERCURY`, `INK`) plus a shade byte for colour variety, and a list of particles in flight.
- `SandView.kt`: a `SurfaceView` with its own `HandlerThread`. That thread runs a `Choreographer` frame callback, steps the simulation, draws the grid into a bitmap and posts it with `lockHardwareCanvas`. The UI thread only records touches.
- `MainActivity.kt`: the look block, the accelerometer, and the Compose chrome (material picker, tools, tilt, drop, clear, theme).

## The simulation
- **Grid:** 240 cells across (about 6 px each on the Pixel 6 Pro), height to match the box. 480 grid steps a second, run as a fixed timestep from the frame time, so it's the same speed at 60 or 120 Hz.
- **Any-way gravity:** the gravity angle falls between two of the eight neighbour directions. Each cell picks one of the two at random in proportion to how close the angle is, then tries down, then the two diagonals either side of it, then (liquids) the two sideways directions. So tilting is smooth instead of snapping in 45° steps. Cells are visited furthest-along-gravity first.
- **Flatness:** the share of steps that run is set by how much of gravity lies in the plane of the screen. Flat on a table almost no steps run, so things barely move, and the CPU rests.
- **Materials:** sand only goes down or diagonally (45° heaps). Water also slides sideways up to 5 cells, stopping over a drop. Mercury falls two cells a step, swaps down through water (and sand through water at 35%), and only slides sideways into cells that touch at least one other mercury cell besides itself, which keeps it in puddles and beads. Mercury rests on sand without soaking in; sand floats on mercury.
- **Chunks:** the grid is split into 16 x 16 chunks. A chunk is only stepped if something in or next to it changed in the last step. Settled heaps cost nothing. The water surface jitters, so its chunks stay awake.
- **No double moves:** a cell is stamped with the step number when it moves. (A two-value parity stamp left stale marks on newly placed cells, which then got stuck asleep in mid-air.)
- **Particles:** a grain with two empty cells below it leaves the grid and becomes a particle with a velocity, so falls accelerate. Grains a finger throws are particles too. Each step they get gravity, a little drag, a speed limit of 4 cells, and a ray-march so they can't pass through walls. Where they hit something they rejoin the grid in the last empty cell, or a neighbour. Up to 5,000 at once; past that, grains fall as plain grid moves.
- **Fingers:** push treats each finger as a solid disc (radius 13 cells). Cells inside it are moved out along the line from the disc's centre, leaned towards the finger's motion. Slow fingers shove material to the first empty cell beyond the disc, or if buried, up to the surface above; fast fingers throw it as particles with the finger's velocity. The disc blocks flow while the finger is down. Positions between touch samples are filled in so a fast swipe sweeps a continuous path.
- **Nothing is lost:** any grain with nowhere to go (a stuck particle, a full particle list, ink drawn over it, settling before a save) goes through `relocate`: right there, else up the column to the surface, else the nearest empty cell found by widening square rings. The first version threw away particles stuck for 60 steps, which lost sand when pushing through deep piles or tilting (Mark noticed, 2026-12-12). The log line prints the totals of each material so this is easy to check.
- **Saving:** on `surfaceDestroyed` (leaving the app) particles are settled and the grid written to `files/sand.bin`. A different grid height on load is lined up on the bottom edge.

## Drawing
- The grid is drawn into an `IntArray`, copied to a 240-wide bitmap and scaled up with filtering off, so cells stay crisp.
- Water gets a light line on cells whose "up" neighbour is empty.
- Mercury's shine is a fake normal: over a 5 x 5 patch, the direction its neighbours thin out, lit from the upper left. Edges facing the light go bright with a specular kick, edges facing away go dark, the inside stays mid grey. Fully surrounded cells skip the patch.
- A frame is only drawn when something moved, the theme changed, or particles are flying.

## Speed (2026-12-12, Pixel 6 Pro with Smooth Display off, so 60 Hz)
- Without help the scheduler left the thread on a slow core: 5 ms just to colour the pixels. A `PerformanceHintManager` session, reporting each frame's work against a 6 ms target, gets it a fast enough core: about 0.6 ms to draw and 3 to 5 ms to simulate 8 steps with water moving.
- If a frame's steps pass 9 ms (everything sliding at once after a big tilt), the rest are skipped, a moment of slow motion instead of a dropped frame. A test that spun gravity round once every 10 seconds held 60 fps with totals unchanged.
- `adb logcat -s mbSand` prints frames a second, work per frame, particles in flight, chunks awake and the amount of each material every 3 seconds.

## Ideas
- A slightly lower angle of repose for sand (real dry sand is about 34°, the grid gives 45°).
- Wet sand that clumps and holds steeper slopes.
- Splashes when fast particles land in water.
- More materials: oil that floats on water, salt that dissolves, a heat source.
