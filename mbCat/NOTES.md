# mbCat: developer notes

A live cat spotter, the second step of mbML in `APP_IDEAS.md` (the handwriting in mbNotes, now mbCapture, was the first). Package `com.markbolding.mbcat`. AGP 9.5.3 / Gradle 9.6.0. Permission: CAMERA only, no INTERNET.

## Mark's choices
- Any cat, not telling his own cats apart. Recognizing particular cats would need a few photos of each and an embedding model (MediaPipe Image Embedder, then nearest neighbour), a possible step two.
- CameraX, MediaPipe Tasks and the camera permission were OK'd by Mark before building (2026-12-12).

## How it works
- **CameraX** binds a `Preview` (into a `PreviewView`, COMPATIBLE mode so it composes inside Compose) and an `ImageAnalysis` (RGBA_8888, keep only latest) to the activity's lifecycle. Both ask for 4:3, about 1280 × 960, so the analysis frame and the preview show the same field of view.
- **MediaPipe Object Detector** (`com.google.mediapipe:tasks-vision` 1.3.0) runs **EfficientDet-Lite0 int8** (COCO, 80 labels, 320 × 320 input) in IMAGE mode on the analysis thread. About 30 ms a frame on the Pixel 6 Pro's CPU. Max 8 results, score floor 0.25; the UI filters by **sure at**.
- Each frame is rotated upright (and mirrored for the front camera) before detection, so the boxes are in upright pixels. The preview box is 3:4, which matches the upright frame, and `Boxes` maps with the same math as PreviewView's FILL_CENTER.
- Results go to the main thread, where the sightings logic runs: a cat at or above **sure at** after more than `GAP_MS` (3 s) without one is a new sighting.
- **snap** copies the last analysis frame, draws the boxes on it with `android.graphics.Canvas`, and saves a JPEG to `Pictures/mbCat` via MediaStore (IS_PENDING while writing).

## Files
- `Detector.kt`: `Det`, `Frame`, `CatDetector` (the `ImageAnalysis.Analyzer`), `saveSnapshot`.
- `MainActivity.kt`: look block, `TokenPicker`, the screen (permission, camera binding, status, sparkline, sightings), `Boxes`, `Sparkline`.
- `assets/efficientdet_lite0.tflite`: the model, 4.6 MB, Apache 2.0, from `storage.googleapis.com/mediapipe-models/object_detector/efficientdet_lite0/int8/latest/`. Kept uncompressed (`androidResources.noCompress`) so MediaPipe can map it.

## Build notes
- `ndk.abiFilters` is arm64-v8a only: MediaPipe's native library for every ABI made the debug APK 116 MB; arm64 alone is about 60 MB.
- CameraX 1.7.0 pulls kotlin-stdlib 2.2.20; it builds fine with the 2.2.10 Compose compiler plugin.

## Ideas
- Telling particular cats apart (see above).
- Auto-snap on each sighting, or a sightings log over days as small multiples.
- EfficientDet-Lite2 for better accuracy at about three times the time, or the GPU delegate.
