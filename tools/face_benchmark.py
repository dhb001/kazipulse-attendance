#!/usr/bin/env python3
"""
KaziPulse face model benchmark (LFW subset, 5-point alignment).

This script measures the bundled MobileFaceNet model the same way the Android app uses it:
  * detect the largest face (YuNet, benchmark-only)
  * align to the ArcFace 112x112 template using eyes, nose and mouth corners
  * L2-normalise the embedding and average it with its horizontal flip
  * compare with cosine similarity

It reports:
  * closed-set identification accuracy (1:N across the identities in the subset)
  * verification TAR at several fixed thresholds and at low false-accept rates
  * an A/B against a plain centre crop, to show the effect of landmark alignment

Usage:
  pip install ai-edge-litert numpy pillow opencv-python-headless
  python tools/face_benchmark.py --lfw /path/to/lfw_subset --yunet /path/to/yunet.onnx

YuNet ONNX (not bundled in this repo; MIT licence, OpenCV Zoo):
  https://github.com/opencv/opencv_zoo/raw/main/models/face_detection_yunet/face_detection_yunet_2023mar.onnx
"""
import argparse
import json
import os
import sys
import numpy as np
from PIL import Image
from ai_edge_litert.interpreter import Interpreter

# ArcFace reference landmarks for a 112x112 aligned face.
# Order: image-left eye, image-right eye, nose tip, image-left mouth corner, image-right mouth corner.
REF_TEMPLATE = np.array([
    [38.2946, 51.6963],
    [73.5318, 51.5014],
    [56.0252, 71.7366],
    [41.5493, 92.3655],
    [70.7299, 92.2041],
], dtype=np.float32)

MODEL_INPUT = 112


def load_model(model_path):
    interp = Interpreter(model_path=model_path, num_threads=4)
    interp.allocate_tensors()
    return interp


def run_embedding(interp, crop_bgr):
    """crop_bgr: 112x112x3 uint8 RGB-ordered crop. Returns flip-averaged L2-normalised embedding."""
    inp = interp.get_input_details()[0]
    out = interp.get_output_details()[0]
    x = crop_bgr.astype(np.float32)
    x = (x - 127.5) / 128.0
    batch = np.stack([x, x[:, ::-1, :]], axis=0).astype(np.float32)  # [2,112,112,3]
    interp.set_tensor(inp['index'], batch)
    interp.invoke()
    emb = interp.get_tensor(out['index']).astype(np.float32)  # [2,192]
    emb0 = emb[0] / (np.linalg.norm(emb[0]) + 1e-12)
    emb1 = emb[1] / (np.linalg.norm(emb[1]) + 1e-12)
    avg = emb0 + emb1
    return avg / (np.linalg.norm(avg) + 1e-12)


def align_face_cv2(img_bgr, landmarks, cv2):
    import numpy as _np
    M, _ = cv2.estimateAffinePartial2D(
        _np.asarray(landmarks, dtype=_np.float32), REF_TEMPLATE, method=cv2.LMEDS
    )
    if M is None:
        raise ValueError('could not estimate alignment transform')
    return cv2.warpAffine(img_bgr, M, (MODEL_INPUT, MODEL_INPUT), borderMode=cv2.BORDER_REPLICATE)


def centre_crop(img_bgr, cv2):
    h, w = img_bgr.shape[:2]
    side = int(round(min(h, w) * 0.60))
    cx, cy = w // 2, h // 2
    x0 = max(0, cx - side // 2)
    y0 = max(0, cy - side // 2)
    crop = img_bgr[y0:y0 + side, x0:x0 + side]
    return cv2.resize(crop, (MODEL_INPUT, MODEL_INPUT), interpolation=cv2.INTER_LINEAR)


def detect_landmarks(detector, img_bgr, cv2):
    h, w = img_bgr.shape[:2]
    detector.setInputSize((w, h))
    _, faces = detector.detect(img_bgr)
    if faces is None or len(faces) == 0:
        return None, 0.0
    # Largest face by area.
    areas = faces[:, 2] * faces[:, 3]
    f = faces[int(np.argmax(areas))]
    eyes = [(f[4], f[5]), (f[6], f[7])]
    eyes.sort(key=lambda p: p[0])
    mouth = [(f[10], f[11]), (f[12], f[13])]
    mouth.sort(key=lambda p: p[0])
    pts = [eyes[0], eyes[1], (f[8], f[9]), mouth[0], mouth[1]]
    return pts, float(f[14])


def tar_at_far(genuine, impostor, max_far):
    """Largest genuine score threshold whose impostor FAR <= max_far."""
    imp = np.sort(np.asarray(impostor, dtype=np.float64))
    n = len(imp)
    # threshold = smallest value with (# impostor >= t)/n <= max_far  -> index n - floor(max_far*n)
    allowed = int(np.floor(max_far * n))
    k = max(0, n - allowed - 1)
    # threshold just above imp[k]; k is index of largest accepted impostor score
    thresh = float(imp[k]) if k < n else float(imp[-1])
    genuine = np.asarray(genuine, dtype=np.float64)
    # accept score >= threshold when using max genuine: choose threshold between imp[k] and imp[k+1]
    t = float((imp[k] + imp[min(k + 1, n - 1)]) / 2.0) if k + 1 < n else float(imp[k] + 1e-6)
    # FAR at t is count(imp >= t)/n = (n-k-1)/n <= max_far
    return float(np.mean(genuine >= t)), float((n - k - 1) / n), t


def evaluate_matrix(E, labels):
    S = E @ E.T
    n = len(labels)
    same = labels[:, None] == labels[None, :]
    iu = np.triu_indices(n, k=1)
    g = S[iu][same[iu]]
    imp = S[iu][~same[iu]]
    return g, imp


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--lfw', required=True, help='folder with one subfolder per identity')
    ap.add_argument('--yunet', required=True, help='path to YuNet ONNX model')
    ap.add_argument('--model', default=os.path.join(os.path.dirname(__file__), '..', 'app', 'src', 'main', 'assets', 'mobilefacenet.tflite'))
    ap.add_argument('--limit', type=int, default=0)
    ap.add_argument('--json-out', default='')
    args = ap.parse_args()

    try:
        import cv2
    except ImportError:
        print('opencv-python-headless is required for the benchmark', file=sys.stderr)
        return 2

    interp = load_model(args.model)
    detector = cv2.FaceDetectorYN_create(args.yunet, '', (250, 250), score_threshold=0.55, nms_threshold=0.3, top_k=5000)

    identities = sorted(d for d in os.listdir(args.lfw) if os.path.isdir(os.path.join(args.lfw, d)))
    data = []  # (identity_index, aligned_emb, centre_emb, detected)
    faces_total = 0
    faces_detected = 0
    for ident in identities:
        idir = os.path.join(args.lfw, ident)
        files = sorted(f for f in os.listdir(idir) if f.lower().endswith(('.jpg', '.jpeg', '.png')))
        if args.limit:
            files = files[:args.limit]
        for fn in files:
            path = os.path.join(idir, fn)
            try:
                pil = Image.open(path).convert('RGB')
            except Exception:
                continue
            rgb = np.asarray(pil)
            bgr = rgb[:, :, ::-1]
            faces_total += 1
            pts, score = detect_landmarks(detector, bgr, cv2)
            centre = centre_crop(bgr, cv2)
            e_centre = run_embedding(interp, centre[:, :, ::-1])
            if pts is not None:
                faces_detected += 1
                aligned = align_face_cv2(bgr, pts, cv2)
                e_align = run_embedding(interp, aligned[:, :, ::-1])
                data.append((len(identities), ident, e_align, e_centre, True))
            else:
                # Detection fallback: centre crop (the LFW images are already roughly aligned).
                data.append((len(identities), ident, e_centre, e_centre, False))

    labels = np.array([d[1] for d in data])
    E_align = np.stack([d[2] for d in data])
    E_centre = np.stack([d[3] for d in data])

    def identification(E):
        # 1:N closed-set: leave-one-out nearest neighbour over all identities.
        S = E @ E.T
        np.fill_diagonal(S, -np.inf)
        nn = np.argmax(S, axis=1)
        correct = np.sum(labels[nn] == labels)
        return float(100.0 * correct / len(labels))

    def enrollment_identification(E, k=3):
        # Simulates the app: first k images per identity are enrolled; later images are probes.
        ident_list = sorted(set(d[1] for d in data))
        templates = {}
        used = set()
        for ident in ident_list:
            idx = [i for i, d in enumerate(data) if d[1] == ident][:k]
            used.update(idx)
            templates[ident] = E[idx]
        probes = [i for i in range(len(data)) if i not in used]
        correct = 0
        for i in probes:
            best_ident, best_score = None, -2.0
            for ident, vecs in templates.items():
                s = float(np.max(vecs @ E[i]))
                if s > best_score:
                    best_score, best_ident = s, ident
            if best_ident == labels[i]:
                correct += 1
        return float(100.0 * correct / max(1, len(probes)))

    def report(name, E):
        g, imp = evaluate_matrix(E, labels)
        out = {
            'loo_identification_accuracy': round(identification(E), 3),
            'enroll3_identification_accuracy': round(enrollment_identification(E, 3), 3),
            'genuine_mean': round(float(np.mean(g)), 4),
            'impostor_mean': round(float(np.mean(imp)), 4),
            'impostor_p999': round(float(np.percentile(imp, 99.9)), 4),
            'impostor_p9999': round(float(np.percentile(imp, 99.99)), 4),
            'genuine_p1': round(float(np.percentile(g, 1)), 4),
            'thresholds': {},
            'tar_at_far': {},
        }
        for t in (0.40, 0.45, 0.50, 0.55, 0.60, 0.65, 0.70):
            out['thresholds'][f'{t:.2f}'] = {
                'tar': round(float(np.mean(g >= t)), 4),
                'far': round(float(np.mean(imp >= t)), 5),
                'accuracy': round(float((np.sum(g >= t) + np.sum(imp < t)) / (len(g) + len(imp))), 4),
            }
        for far in (0.01, 0.001, 0.0001):
            tar, actual_far, thr = tar_at_far(g, imp, far)
            # more conservative estimate: use threshold = highest impostor score allowed + epsilon
            out['tar_at_far'][f'{far:g}'] = {'tar': round(tar, 4), 'far': round(actual_far, 5), 'threshold': round(thr, 4)}
        return out

    result = {
        'images': faces_total,
        'images_detected': faces_detected,
        'identities': len(identities),
        'detection_rate': round(faces_detected / max(1, faces_total), 4),
        'aligned': report('aligned', E_align),
        'centre_crop': report('centre_crop', E_centre),
    }
    print(json.dumps(result, indent=2))
    if args.json_out:
        with open(args.json_out, 'w') as f:
            json.dump(result, f, indent=2)
    return 0


if __name__ == '__main__':
    sys.exit(main())
