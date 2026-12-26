# mbSand

A sand box in your hand: push sand, water and mercury around with a finger, or tilt the phone and let gravity pour them about. In the same paper-and-ink style as the other apps, with the materials in colour.

The physics is a real continuum simulation (the material point method, the same family of method used for the snow in Frozen), run on the phone's graphics chip, so the materials move like stuff rather than like pixels.

- **Three materials that behave differently:**
  - **Sand** piles into heaps with sloping sides, slides in avalanches when the slope gets too steep, and stays where you leave it. Wet sand under water looks darker.
  - **Water** runs, sloshes, splashes and levels out.
  - **Mercury** is three times as heavy as water and has surface tension: it pulls itself into blobs and beads, splashes into round droplets, rolls along together and sinks under water. It looks like chrome.
- **Ink** draws walls, cups and ramps that nothing can move. Erase rubs out ink, and any material under your finger.
- **Tilt** the phone and everything slides and pours towards the low side. A quick shake sloshes it. Lying flat on a table, nothing slides. Turn tilt off and everything falls to the bottom of the screen, whichever way you hold it.
- **Push:** drag a finger through it to plough it aside. Flick to throw it. Several fingers work at once.
- **Pour:** touch and hold to pour the chosen material from your fingertip.
- **drop** lets a block of the material fall from the top. **clear** (tap twice) empties the box.
- The box is kept when you leave the app and comes back as you left it. Nothing is ever lost or made except by pouring, dropping, erasing and clearing.

The screen stays in portrait, so turning the phone tips the sand instead of turning the picture.

Permissions: none. The accelerometer needs no permission. No libraries beyond the usual Compose ones.
