# mbCat

A cat spotter. Point the camera at a cat and mbCat draws a red box around it with how sure it is, in the same paper-and-ink style as the other apps. It works on any cat, not on telling particular cats apart.

Everything runs on the phone. The model is built into the app, it has no internet access, and no picture leaves the phone unless you share a snapshot yourself.

## Using it
- The first time, Android asks to let mbCat use the camera. If you say no, **allow camera** asks again, and **open settings** goes to the app's permissions.
- Each cat in view gets a red box and a label such as *cat 92%*. Below the picture it says **Cat**, **2 cats** or *No cat*, and how long the phone took to look at the last frame.
- The **sparkline** shows how sure it has been about a cat over the last minute. The dashed line is the **sure at** level; the line turns red above it.
- **sure at 30% 50% 70% 90%** sets how sure it has to be to count. Lower finds more cats and more mistakes.
- A **sighting** is a cat coming into view after at least three seconds without one. The count next to **Cats** is this time's sightings, their times are listed below, and the total since installing is kept.
- **snap** saves the current picture, with its boxes drawn in, to **Pictures/mbCat**.
- **back / front** switches cameras.
- **cats / all** shows only cats, or boxes everything the model knows (people, dogs, cups, chairs, about 80 kinds of thing) in ink.
- **◐ / ○ / ●** cycles auto, light and dark.

## Notes
- The only permission is the camera. Snapshots go to Pictures through Android's media store, which needs no storage permission.
- It's a general object detector, so a cat curled up, far away or half hidden may score low. Lower **sure at** for those, or get closer.
