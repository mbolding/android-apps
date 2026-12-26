# mbGauss: developer notes

The first app. A live magnetometer gaussmeter plus a list of every sensor on the phone. Package `com.markbolding.pixelgauss`. AGP 9.5.3 / Gradle 9.6.0.

## What it does
- |B| in µT and G, **tare** to subtract Earth's field, a |B| sparkline with preset scales (auto, 100, 500, 1k, 5k µT), X/Y/Z small multiples on a shared scale, CSV logging through the system save dialog, and a Sensors tab.
- **Vector plot:** one panel with a selectable view: face (x right, y up, +z toward you), top (x right, z down, +y toward you) and side (z left, y up, +x toward you). Every view is right-handed. The in-plane part is an arrow with a 3 s trail; the line-of-sight part is ⊙ (toward you) or ⊗ (away) at the origin, sized by magnitude. A readout gives the in-plane magnitude and angle plus the out-of-plane component.

## Lessons
- Read the changing state (`mag.tick`) inside the Canvas draw block, not only in the composable around it, or Compose skips redraws and the plots update in jumps.
- The activity handles uiMode and the other config changes itself. Before 0.2 a light/dark switch rebuilt it, and `onDestroy` closed the CSV.

## Ideas
- Plot or log any sensor picked from the Sensors tab (mbLog now does this).
- Higher sample rates (the manifest already has HIGH_SAMPLING_RATE_SENSORS).
- MRI 5 gauss line mode: log field strength along a walked path, beep at a threshold.
- A BLE link to Adafruit CLUE or Bluefruit boards, or USB serial to CircuitPython boards.
