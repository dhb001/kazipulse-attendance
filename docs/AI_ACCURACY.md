# AI accuracy — what is measured and what is not

## The model and pipeline

- Model: MobileFaceNet TFLite, bundled at
  `app/src/main/assets/mobilefacenet.tflite` (5,233,396 bytes; SHA-256
  `d8ba40c0127fb8ca9917e8fddc79bbbda063657bc92a496d34da0bc8a760443b`;
  TFL3 flatbuffer with `[2,112,112,3]` float32 input, `[2,192]` output).
  Provenance: `syaringan357/Android-MobileFaceNet-MTCNN-FaceAntiSpoofing`
  (MIT) including the model from `sirius-ai/MobileFaceNet_TF` (Apache-2.0).
- Preprocessing: ML Kit bundled face detection (accurate mode) supplies
  5 landmarks. Eyes and mouth corners are sorted by x, then a 5-point
  similarity transform aligns the face into the ArcFace 112×112 template
  (`[[38.2946,51.6963],[73.5318,51.5014],[56.0252,71.7366],
  [41.5493,92.3655],[70.7299,92.2041]]`) with bilinear sampling. Input is RGB
  `(x - 127.5) / 128`, layout NCHW.
- Flip-average: the aligned crop and its horizontal mirror are inferred
  together in one batch-2 LiteRT call, each 192-d output is L2-normalised,
  then averaged and renormalised.
- Quality gate before inference (`FaceGate`): face width ≥ 22% of frame,
  |yaw| ≤ 22°, |roll| ≤ 22°, |pitch| ≤ 20°, at least one eye open probability
  ≥ 0.35.
- Matching: worker score is the max cosine over their 1–5 template samples.
  Margin rule: top1 − top2 ≥ 0.04, else ambiguous. Strong match logs on the
  first frame when score ≥ threshold + 0.04 and margin ≥ 0.06; borderline
  matches need a second matching frame within 1.2 s.
- Thresholds: workspace default 0.50; presets Easy 0.45 / Balanced 0.50 /
  Strict 0.58; server accepts 0.40–0.85.

## Measured benchmark (LFW subset)

Script: `tools/face_benchmark.py`. Saved result:
`docs/benchmarks/lfw_mobilefacenet_aligned.json`.

Dataset used: an LFW subset of **80 identities / 860 images**; 860/860 faces
detected (100% detection rate) by YuNet (OpenCV Zoo) during the benchmark.
The script uses `ai-edge-litert`, NumPy, Pillow, OpenCV headless and runs the
exact bundled TFLite model with the same alignment template and flip-average.

Results:

| Metric | 5-point aligned + flip avg | Centre crop baseline |
| --- | --- | --- |
| Leave-one-out 1:N identification accuracy | **99.884%** | 95.93% |
| 3-enroll 1:N identification accuracy | 99.839% | 95.0% |
| Genuine cosine mean | 0.7539 | 0.6355 |
| Impostor cosine mean | 0.0206 | 0.0412 |
| Impostor cosine p99.9 | 0.4537 | — |
| Genuine cosine p1 | 0.4678 | — |

Aligned verification operating points:

| Threshold | TAR | FAR | Verification accuracy |
| --- | --- | --- | --- |
| 0.40 | 99.56% | 0.356% | 99.64% |
| 0.45 | 99.21% | 0.107% | 99.88% |
| 0.50 | 98.52% | 0.034% | 99.93% |
| 0.55 | 97.22% | 0.008% | 99.92% |
| 0.60 | 94.11% | 0.002% | — |
| 0.65 | 87.28% | 0.001% | — |
| 0.70 | 75.41% | 0.000% | — |

TAR at fixed FAR (aligned): 99.71% @ 1% FAR (threshold 0.3511), 99.17% @
0.1% FAR (0.4538), 97.6% @ 0.01% FAR (0.5392).

### Reproduce

```bash
pip install ai-edge-litert numpy pillow opencv-python-headless
python tools/face_benchmark.py --lfw /path/to/lfw/subset --yunet /path/to/yunet.onnx
```

The benchmark's face detector is YuNet, not the ML Kit detector used on the
phone; detector differences on real photos/video frames are not captured by
this benchmark.

## Honest limitations

- **LFW is a lab dataset, not a field guarantee.** The subset is 80 identities
  and 860 images. Real sites have motion blur, hard shadows, dust, low-end
  cameras, varying head coverings and changing appearance over time. Do not
  promise >99% real-world accuracy from this benchmark.
- **The benchmark measures identification with one detector (YuNet), while the
  app uses ML Kit detection/landmarks on device.** The alignment template and
  model are identical, but landmark noise on device is unmeasured.
- **No on-device latency, throughput, memory or thermal measurements exist in
  this repo.** The implementation is designed for speed (one batch-2 LiteRT
  CPU call per accepted frame, 2 threads, weight cache, early quality gate,
  largest-face crop, 640×480 KEEP_ONLY_LATEST analysis) but no phone timings
  have been recorded here.
- **No liveness / anti-spoofing in v1.** A printed photo or a video on another
  phone is not detected as an attack. Never claim the scanner rejects photos
  or videos.
- **Threshold trade-off** (from the measured aligned table): lowering the
  threshold accepts more borderline genuine matches but raises FAR; raising it
  reduces impostor accepts but rejects more genuine users. Choosing Easy (0.45)
  vs Strict (0.58) is a product decision; the app labels these as sensitivity
  presets with the measured trade-off.
- Model licensing/provenance is documented in `docs/THIRD_PARTY_NOTICES.md`;
  verify licence obligations before commercial redistribution.
