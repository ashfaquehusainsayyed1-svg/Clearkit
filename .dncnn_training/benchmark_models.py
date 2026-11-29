import json
import math
import time
from pathlib import Path

import numpy as np
import onnxruntime as ort
from PIL import Image
from scipy.ndimage import gaussian_filter

BASE_DIR = Path(__file__).resolve().parent


def psnr_np(clean, test):
    mse = float(np.mean((clean - test) ** 2))
    return 99.0 if mse <= 1e-12 else 10.0 * math.log10(1.0 / mse)


def ssim_np(img1, img2):
    C1, C2 = 0.01 ** 2, 0.03 ** 2
    x, y = img1.astype(np.float64), img2.astype(np.float64)
    mu1, mu2 = gaussian_filter(x, 1.5, truncate=3.5), gaussian_filter(y, 1.5, truncate=3.5)
    mu1_sq, mu2_sq, mu1_mu2 = mu1 * mu1, mu2 * mu2, mu1 * mu2
    s1 = np.maximum(0.0, gaussian_filter(x * x, 1.5, truncate=3.5) - mu1_sq)
    s2 = np.maximum(0.0, gaussian_filter(y * y, 1.5, truncate=3.5) - mu2_sq)
    s12 = gaussian_filter(x * y, 1.5, truncate=3.5) - mu1_mu2
    m = ((2.0 * mu1_mu2 + C1) * (2.0 * s12 + C2)) / ((mu1_sq + mu2_sq + C1) * (s1 + s2 + C2) + 1e-12)
    return float(np.mean(m[5:-5, 5:-5] if m.shape[0] > 16 else m))


def edge_l1(clean, test):
    return float(0.5 * (np.mean(np.abs(np.abs(clean[:, 1:] - clean[:, :-1]) - np.abs(test[:, 1:] - test[:, :-1]))) +
                        np.mean(np.abs(np.abs(clean[1:, :] - clean[:-1, :]) - np.abs(test[1:, :] - test[:-1, :])))))


def load_256(path: Path):
    img = Image.open(path).convert("L")
    w, h = img.size
    if w < 256 or h < 256:
        s = max(256.0 / w, 256.0 / h)
        img = img.resize((int(math.ceil(w * s)), int(math.ceil(h * s))), Image.Resampling.BICUBIC)
        w, h = img.size
    x0, y0 = (w - 256) // 2, (h - 256) // 2
    return np.asarray(img.crop((x0, y0, x0 + 256, y0 + 256)), dtype=np.float32) / 255.0


def run_ort_bench(onnx_path: Path, clean_imgs: list, sigmas=(0, 15, 25, 50)):
    so = ort.SessionOptions()
    so.intra_op_num_threads = 4
    sess = ort.InferenceSession(str(onnx_path), so, providers=["CPUExecutionProvider"])
    in_name, out_name = sess.get_inputs()[0].name, sess.get_outputs()[0].name
    dummy = clean_imgs[0][None, None, :, :].astype(np.float32)
    for _ in range(3):
        sess.run([out_name], {in_name: dummy})
    times = []
    for img in clean_imgs[:15]:
        t0 = time.perf_counter()
        sess.run([out_name], {in_name: img[None, None, :, :].astype(np.float32)})
        times.append((time.perf_counter() - t0) * 1000.0)
    metrics = {}
    rng = np.random.default_rng(777)
    for sig in sigmas:
        ps, ss, ed, nps, nss = [], [], [], [], []
        for clean in clean_imgs:
            noisy = clean.copy() if sig == 0 else np.clip(clean + rng.normal(0.0, sig / 255.0, size=clean.shape).astype(np.float32), 0.0, 1.0)
            nps.append(psnr_np(clean, noisy))
            nss.append(ssim_np(clean, noisy))
            pred = np.clip(sess.run([out_name], {in_name: noisy[None, None, :, :]})[0].squeeze(), 0.0, 1.0)
            ps.append(psnr_np(clean, pred))
            ss.append(ssim_np(clean, pred))
            ed.append(edge_l1(clean, pred))
        metrics[str(sig)] = {
            "noisy_psnr": round(float(np.mean(nps)), 3),
            "noisy_ssim": round(float(np.mean(nss)), 4),
            "psnr": round(float(np.mean(ps)), 3),
            "ssim": round(float(np.mean(ss)), 4),
            "edge_l1": round(float(np.mean(ed)), 5),
        }
    return {"model": onnx_path.name, "median_ms": round(float(np.median(times)), 2), "metrics": metrics}


def main():
    splits = json.loads((BASE_DIR / "dataset_splits.json").read_text())
    test_imgs = [load_256(BASE_DIR / "cc0_natural" / fn) for fn in splits["heldout_test"]]
    report = {
        "test_image_count": len(test_imgs),
        "old_qualcomm_dncnn": run_ort_bench(BASE_DIR / "orig" / "dncnn.onnx", test_imgs),
        "new_clearkit_ai_v1": run_ort_bench(BASE_DIR / "candidate" / "dncnn-clearkit-v1.onnx", test_imgs),
    }
    out_path = BASE_DIR / "candidate" / "benchmark_report.json"
    tmp_path = BASE_DIR / "candidate" / "benchmark_report.json.tmp"
    tmp_path.write_text(json.dumps(report, indent=2))
    tmp_path.replace(out_path)
    print(json.dumps(report, indent=2), flush=True)


if __name__ == "__main__":
    main()
