# Third-party notices

KaziPulse itself is released under the MIT License (see `LICENSE`). This file
lists third-party components bundled with or used to build and benchmark the
project. License texts that are shipped in this repository are linked below.

## Face recognition model

`app/src/main/assets/mobilefacenet.tflite`

- Size: 5,233,396 bytes
- SHA-256: `d8ba40c0127fb8ca9917e8fddc79bbbda063657bc92a496d34da0bc8a760443b`
- Obtained from `syaringan357/Android-MobileFaceNet-MTCNN-FaceAntiSpoofing`
  (repository licensed MIT), which distributes the model from
  `sirius-ai/MobileFaceNet_TF` (Apache License 2.0).
- Changes: none. The model file is bundled byte-for-byte and is verified at
  build/test time by `ModelAssetTest` (size, SHA-256, TFLite `TFL3` header).

## Fonts

Barlow and Barlow Condensed (SIL Open Font License 1.1):

- `app/src/main/res/font/barlow_*.ttf`
- `app/src/main/res/font/barlowcondensed_*.ttf`
- License texts: `licenses/OFL-Barlow.txt`, `licenses/OFL-BarlowCondensed.txt`

## Android runtime libraries

These are pulled from Maven Central / Google Maven at build time and packaged
into the APK. All are Apache License 2.0 unless noted:

- AndroidX Core KTX, Activity Compose, Lifecycle
- Jetpack Compose (UI, Graphics, Material 3, Material Icons Extended)
- AndroidX CameraX (core, camera2, lifecycle, view)
- ML Kit Face Detection (bundled) — Google APIs Terms / ML Kit terms
- LiteRT (`com.google.ai.edge.litert:litert`) — Apache License 2.0
- AndroidX WorkManager
- Kotlin standard library, kotlinx.coroutines — Apache License 2.0

Test-only dependencies:

- JUnit 4.13.2 — Eclipse Public License 1.0
- `org.json:json:20240303` — Public Domain / JSON License (only used in JVM
  unit tests, not packaged in the APK)

## Benchmark tooling (not packaged in the APK)

`tools/face_benchmark.py` and the saved result in
`docs/benchmarks/lfw_mobilefacenet_aligned.json` use, when re-run:

- `opencv-python-headless` and the YuNet face detector from OpenCV Zoo
  (Apache License 2.0)
- `ai-edge-litert` (Apache License 2.0)
- NumPy (BSD-3-Clause), Pillow (HPND)
- Labelled Faces in the Wild (LFW) dataset — used for accuracy measurement
  only; images are not redistributed in this repository.

## AI/OpenCode assets

The eight imported Android skills in `.opencode/skills/` are Google LLC
materials licensed under the Apache License 2.0 (see
`.opencode/skills/licenses/android-skills-LICENSE.txt` and
`.opencode/skills/frontend-design/LICENSE.txt`). The four `kazipulse-*`
skills and two `kazipulse-*` agents are original project files under this
repository's MIT license.
