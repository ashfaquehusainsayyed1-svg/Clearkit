import argparse
import copy
import hashlib
import json
import math
import os
import random
import shutil
import time
import zipfile
from pathlib import Path

import numpy as np
import onnx
import onnxruntime as ort
import torch
import torch.nn as nn
import torch.nn.functional as F
from PIL import Image
from scipy.ndimage import gaussian_filter

BASE_DIR = Path(__file__).resolve().parent


class DnCNN17(nn.Module):
    def __init__(self, in_nc=1, out_nc=1, nc=64, nb=17):
        super().__init__()
        layers = [
            nn.Conv2d(in_nc, nc, kernel_size=3, stride=1, padding=1, bias=True),
            nn.ReLU(inplace=True),
        ]
        for _ in range(nb - 2):
            layers.append(nn.Conv2d(nc, nc, kernel_size=3, stride=1, padding=1, bias=False))
            layers.append(nn.BatchNorm2d(nc, eps=1e-4, momentum=0.1))
            layers.append(nn.ReLU(inplace=True))
        layers.append(nn.Conv2d(nc, out_nc, kernel_size=3, stride=1, padding=1, bias=True))
        self.model = nn.Sequential(*layers)
        self._init_weights()

    def _init_weights(self):
        mods = list(self.model.modules())
        last_conv = [m for m in mods if isinstance(m, nn.Conv2d)][-1]
        for m in mods:
            if isinstance(m, nn.Conv2d):
                if m is last_conv:
                    nn.init.normal_(m.weight, mean=0.0, std=1e-3)
                    if m.bias is not None:
                        nn.init.zeros_(m.bias)
                else:
                    nn.init.kaiming_normal_(m.weight, a=0.0, mode="fan_in", nonlinearity="relu")
                    if m.bias is not None:
                        nn.init.zeros_(m.bias)
            elif isinstance(m, nn.BatchNorm2d):
                nn.init.ones_(m.weight)
                nn.init.zeros_(m.bias)

    def forward(self, x):
        return x - self.model(x)


class ExportDnCNN17(nn.Module):
    def __init__(self, fused_seq: nn.Sequential):
        super().__init__()
        self.model = fused_seq

    def forward(self, image):
        noise = self.model(image)
        return torch.clamp(image - noise, 0.0, 1.0)


def fuse_dncnn_for_inference(trained_model: DnCNN17) -> ExportDnCNN17:
    src = copy.deepcopy(trained_model).eval().cpu()
    seq = src.model
    fused_layers = []
    i = 0
    while i < len(seq):
        m = seq[i]
        if i + 1 < len(seq) and isinstance(m, nn.Conv2d) and isinstance(seq[i + 1], nn.BatchNorm2d):
            fused_layers.append(torch.nn.utils.fuse_conv_bn_eval(m, seq[i + 1]))
            i += 2
        else:
            fused_layers.append(m)
            i += 1
    return ExportDnCNN17(nn.Sequential(*fused_layers)).eval()


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        while True:
            chunk = f.read(1024 * 1024)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


def atomic_write_text(path: Path, text: str):
    tmp = path.with_suffix(path.suffix + ".tmp")
    with open(tmp, "w", encoding="utf-8") as f:
        f.write(text)
        f.flush()
        os.fsync(f.fileno())
    os.replace(tmp, path)


def save_checkpoint_atomic(ckpt_dir: Path, state: dict, is_best: bool = False):
    ckpt_dir.mkdir(parents=True, exist_ok=True)
    latest = ckpt_dir / "checkpoint_latest.pt"
    latest_sha = ckpt_dir / "checkpoint_latest.pt.sha256"
    prev = ckpt_dir / "checkpoint_prev.pt"
    prev_sha = ckpt_dir / "checkpoint_prev.pt.sha256"
    tmp = ckpt_dir / "checkpoint_latest.pt.tmp"
    tmp_sha = ckpt_dir / "checkpoint_latest.pt.sha256.tmp"

    # 1. Serialize to temp file + flush & fsync
    with open(tmp, "wb") as f:
        torch.save(state, f)
        f.flush()
        os.fsync(f.fileno())

    # 2. Verify temp archive integrity (ZIP CRC check) before touching latest/prev
    with zipfile.ZipFile(tmp, "r") as zf:
        bad = zf.testzip()
        if bad is not None:
            raise RuntimeError(f"Checkpoint zip corruption detected in entry {bad}")

    digest = sha256_file(tmp)
    with open(tmp_sha, "w", encoding="utf-8") as f:
        f.write(f"{digest}  checkpoint_latest.pt\n")
        f.flush()
        os.fsync(f.fileno())

    # 3. Rotate existing verified latest -> prev only after temp passes verification
    if latest.exists() and latest_sha.exists():
        try:
            expected = latest_sha.read_text().strip().split()[0]
            if sha256_file(latest) == expected:
                shutil.copy2(latest, prev.with_suffix(".pt.rot"))
                os.replace(prev.with_suffix(".pt.rot"), prev)
                atomic_write_text(prev_sha, f"{expected}  checkpoint_prev.pt\n")
        except Exception:
            pass

    # 4. Atomically swap temp -> latest
    os.replace(tmp, latest)
    os.replace(tmp_sha, latest_sha)

    if is_best:
        best_pt = ckpt_dir / "best_checkpoint.pt"
        best_sha = ckpt_dir / "best_checkpoint.pt.sha256"
        best_tmp = ckpt_dir / "best_checkpoint.pt.tmp"
        shutil.copy2(latest, best_tmp)
        os.replace(best_tmp, best_pt)
        atomic_write_text(best_sha, f"{digest}  best_checkpoint.pt\n")

    progress = {
        "epoch": state["epoch"],
        "total_epochs": state["train_config"]["epochs"],
        "global_step": state["global_step"],
        "best_epoch": state["best_epoch"],
        "best_score": state["best_score"],
        "epochs_no_improve": state["epochs_no_improve"],
        "latest_sha256": digest,
        "checkpoint_path": str(latest),
        "updated_utc": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
    }
    atomic_write_text(ckpt_dir / "training_progress.json", json.dumps(progress, indent=2))


def verify_and_load_checkpoint(ckpt_path: Path, sha_path: Path):
    if not ckpt_path.exists() or ckpt_path.stat().st_size == 0:
        raise FileNotFoundError(f"Missing checkpoint: {ckpt_path}")
    if not sha_path.exists():
        raise FileNotFoundError(f"Missing checksum file: {sha_path}")

    expected = sha_path.read_text().strip().split()[0]
    actual = sha256_file(ckpt_path)
    if actual != expected:
        raise ValueError(f"SHA-256 mismatch on {ckpt_path.name}: expected {expected}, got {actual}")

    with zipfile.ZipFile(ckpt_path, "r") as zf:
        bad = zf.testzip()
        if bad is not None:
            raise ValueError(f"Corrupted archive entry {bad} in {ckpt_path.name}")

    state = torch.load(ckpt_path, map_location="cpu", weights_only=False)
    required_keys = {
        "schema_version",
        "epoch",
        "global_step",
        "model_state_dict",
        "ema_model_state_dict",
        "optimizer_state_dict",
        "scheduler_state_dict",
        "best_score",
        "best_epoch",
        "epochs_no_improve",
        "history",
        "rng_states",
    }
    missing = required_keys - set(state.keys())
    if missing:
        raise ValueError(f"Missing keys in {ckpt_path.name}: {sorted(missing)}")

    for sd_key in ("model_state_dict", "ema_model_state_dict"):
        for k, tensor in state[sd_key].items():
            if torch.is_floating_point(tensor) and not torch.isfinite(tensor).all():
                raise ValueError(f"Non-finite weights detected in {sd_key}[{k}]")
    return state, actual


def load_latest_valid_checkpoint(ckpt_dir: Path):
    candidates = [
        (ckpt_dir / "checkpoint_latest.pt", ckpt_dir / "checkpoint_latest.pt.sha256"),
        (ckpt_dir / "checkpoint_prev.pt", ckpt_dir / "checkpoint_prev.pt.sha256"),
        (ckpt_dir / "best_checkpoint.pt", ckpt_dir / "best_checkpoint.pt.sha256"),
    ]
    errors = []
    for pt_path, sha_path in candidates:
        if not pt_path.exists():
            continue
        try:
            state, digest = verify_and_load_checkpoint(pt_path, sha_path)
            return pt_path, digest, state, errors
        except Exception as exc:
            errors.append(f"{pt_path.name}: {exc}")
    return None, None, None, errors


def psnr_np(clean: np.ndarray, test: np.ndarray) -> float:
    mse = float(np.mean((clean - test) ** 2))
    if mse <= 1e-12:
        return 99.0
    return 10.0 * math.log10(1.0 / mse)


def ssim_np(img1: np.ndarray, img2: np.ndarray) -> float:
    C1, C2 = 0.01 ** 2, 0.03 ** 2
    x, y = img1.astype(np.float64), img2.astype(np.float64)
    mu1 = gaussian_filter(x, sigma=1.5, truncate=3.5)
    mu2 = gaussian_filter(y, sigma=1.5, truncate=3.5)
    mu1_sq, mu2_sq, mu1_mu2 = mu1 * mu1, mu2 * mu2, mu1 * mu2
    sigma1_sq = np.maximum(0.0, gaussian_filter(x * x, sigma=1.5, truncate=3.5) - mu1_sq)
    sigma2_sq = np.maximum(0.0, gaussian_filter(y * y, sigma=1.5, truncate=3.5) - mu2_sq)
    sigma12 = gaussian_filter(x * y, sigma=1.5, truncate=3.5) - mu1_mu2
    ssim_map = ((2.0 * mu1_mu2 + C1) * (2.0 * sigma12 + C2)) / ((mu1_sq + mu2_sq + C1) * (sigma1_sq + sigma2_sq + C2) + 1e-12)
    if ssim_map.shape[0] > 16 and ssim_map.shape[1] > 16:
        ssim_map = ssim_map[5:-5, 5:-5]
    return float(np.mean(ssim_map))


def extract_high_detail_patches(img_arr: np.ndarray, patch_size: int, count: int, rng: random.Random):
    h, w = img_arr.shape
    if h < patch_size or w < patch_size:
        return []
    candidates = []
    for _ in range(count * 3):
        y0 = rng.randint(0, h - patch_size)
        x0 = rng.randint(0, w - patch_size)
        p = img_arr[y0:y0 + patch_size, x0:x0 + patch_size]
        std = float(p.std())
        if std < 0.025:
            continue
        gx = float(np.abs(np.diff(p, axis=1)).mean())
        gy = float(np.abs(np.diff(p, axis=0)).mean())
        candidates.append((gx + gy + 0.5 * std, p))
    if not candidates:
        p = img_arr[(h - patch_size) // 2:(h + patch_size) // 2, (w - patch_size) // 2:(w + patch_size) // 2]
        return [p]
    candidates.sort(key=lambda t: t[0], reverse=True)
    top_n = max(1, count // 2)
    picked = [c[1] for c in candidates[:top_n]]
    rest = candidates[top_n:]
    if rest:
        rng.shuffle(rest)
        picked += [c[1] for c in rest[:count - len(picked)]]
    return picked


def load_center_crop(path: Path, size: int = 128) -> np.ndarray:
    img = Image.open(path).convert("L")
    w, h = img.size
    if w < size or h < size:
        scale = max(float(size) / w, float(size) / h)
        img = img.resize((int(math.ceil(w * scale)), int(math.ceil(h * scale))), Image.Resampling.BICUBIC)
        w, h = img.size
    x0, y0 = (w - size) // 2, (h - size) // 2
    return np.asarray(img.crop((x0, y0, x0 + size, y0 + size)), dtype=np.float32) / 255.0


def evaluate_batched_val(model: nn.Module, val_stack: np.ndarray, sigmas=(0, 15, 25, 50)):
    model.eval()
    results = {}
    rng = np.random.default_rng(12345)
    with torch.no_grad():
        for sig in sigmas:
            noisy = val_stack if sig == 0 else np.clip(val_stack + rng.normal(0.0, sig / 255.0, size=val_stack.shape).astype(np.float32), 0.0, 1.0)
            t_in = torch.from_numpy(noisy[:, None, :, :]).to(memory_format=torch.channels_last)
            preds = torch.clamp(model(t_in), 0.0, 1.0).squeeze(1).numpy()
            results[sig] = (
                float(np.mean([psnr_np(val_stack[i], preds[i]) for i in range(val_stack.shape[0])])),
                float(np.mean([ssim_np(val_stack[i], preds[i]) for i in range(val_stack.shape[0])])),
            )
    model.train()
    return results


def gradient_loss(pred: torch.Tensor, target: torch.Tensor) -> torch.Tensor:
    dx = F.l1_loss(pred[:, :, :, 1:] - pred[:, :, :, :-1], target[:, :, :, 1:] - target[:, :, :, :-1])
    dy = F.l1_loss(pred[:, :, 1:, :] - pred[:, :, :-1, :], target[:, :, 1:, :] - target[:, :, :-1, :])
    return dx + dy


def resolve_or_create_splits(data_dir: Path, manifest_path: Path, splits_path: Path):
    if splits_path.exists():
        splits = json.loads(splits_path.read_text())
        train_files = [data_dir / fn for fn in splits["train"] if (data_dir / fn).exists()]
        val_files = [data_dir / fn for fn in splits["val"] if (data_dir / fn).exists()]
        test_files = [data_dir / fn for fn in splits["heldout_test"] if (data_dir / fn).exists()]
        if len(train_files) >= 500 and len(val_files) >= 16 and len(test_files) >= 20:
            return train_files, val_files, test_files

    split_rng = random.Random(20261126)
    manifest = json.loads(manifest_path.read_text())
    all_files = [data_dir / item["filename"] for item in manifest["images"]]
    all_files = [p for p in all_files if p.exists()]
    split_rng.shuffle(all_files)
    test_files, val_files, train_files = all_files[:30], all_files[30:54], all_files[54:]
    atomic_write_text(splits_path, json.dumps({
        "train": [p.name for p in train_files],
        "val": [p.name for p in val_files],
        "heldout_test": [p.name for p in test_files],
    }, indent=2))
    return train_files, val_files, test_files


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--data-dir", default=str(BASE_DIR / "cc0_natural"))
    parser.add_argument("--manifest", default=str(BASE_DIR / "cc0_manifest.json"))
    parser.add_argument("--splits-file", default=str(BASE_DIR / "dataset_splits.json"))
    parser.add_argument("--ckpt-dir", default=str(BASE_DIR / "checkpoints"))
    parser.add_argument("--out-dir", default=str(BASE_DIR / "candidate"))
    parser.add_argument("--epochs", type=int, default=60)
    parser.add_argument("--steps-per-epoch", type=int, default=22)
    parser.add_argument("--batch-size", type=int, default=32)
    parser.add_argument("--patch-size", type=int, default=40)
    parser.add_argument("--patches-per-image", type=int, default=8)
    parser.add_argument("--lr", type=float, default=1.5e-3)
    parser.add_argument("--threads", type=int, default=6)
    parser.add_argument("--patience", type=int, default=14)
    parser.add_argument("--max-seconds", type=int, default=0)
    args = parser.parse_args()

    torch.set_num_threads(args.threads)
    torch.manual_seed(2026)
    np.random.seed(2026)
    rng = random.Random(20261126)

    data_dir = Path(args.data_dir)
    manifest_path = Path(args.manifest)
    splits_path = Path(args.splits_file)
    ckpt_dir = Path(args.ckpt_dir)
    out_dir = Path(args.out_dir)
    ckpt_dir.mkdir(parents=True, exist_ok=True)
    out_dir.mkdir(parents=True, exist_ok=True)

    train_files, val_files, test_files = resolve_or_create_splits(data_dir, manifest_path, splits_path)
    print(f"Dataset split (zero overlap): train={len(train_files)}, val={len(val_files)}, heldout_test={len(test_files)}", flush=True)

    t_load0 = time.time()
    patch_rng = random.Random(20261126)
    train_patches = []
    for p in train_files:
        try:
            arr = np.asarray(Image.open(p).convert("L"), dtype=np.float32) / 255.0
            train_patches.extend(extract_high_detail_patches(arr, args.patch_size, args.patches_per_image, patch_rng))
        except Exception:
            continue
    train_bank = np.stack(train_patches, axis=0)
    val_stack = np.stack([load_center_crop(p, 128) for p in val_files], axis=0)
    print(f"Extracted {train_bank.shape[0]} patches ({args.patch_size}x{args.patch_size}) & {val_stack.shape[0]} val crops in {time.time()-t_load0:.1f}s", flush=True)

    model = DnCNN17(in_nc=1, out_nc=1, nc=64, nb=17).to(memory_format=torch.channels_last)
    ema_model = copy.deepcopy(model)
    for p in ema_model.parameters():
        p.requires_grad_(False)

    optimizer = torch.optim.AdamW(model.parameters(), lr=args.lr, weight_decay=1e-4)
    total_steps = args.epochs * args.steps_per_epoch
    warmup_steps = min(50, max(1, total_steps // 12))

    def lr_lambda(step):
        if step < warmup_steps:
            return max(0.1, float(step + 1) / float(warmup_steps))
        prog = float(step - warmup_steps) / max(1.0, float(total_steps - warmup_steps))
        return max(0.01, 0.5 * (1.0 + math.cos(math.pi * prog)))

    scheduler = torch.optim.lr_scheduler.LambdaLR(optimizer, lr_lambda)

    sigma_choices = [15.0, 15.0, 15.0, 25.0, 25.0, 25.0, 50.0, 50.0, 50.0, 5.0, 0.0]
    best_score, best_epoch, epochs_no_improve = -1e9, 0, 0
    history = []
    start_epoch = 1
    global_step = 0

    ckpt_path, ckpt_digest, ckpt_state, ckpt_errors = load_latest_valid_checkpoint(ckpt_dir)
    for err in ckpt_errors:
        print(f"[RECOVERY_WARN] Rejected corrupted/incomplete checkpoint -> {err}", flush=True)

    if ckpt_state is not None:
        model.load_state_dict(ckpt_state["model_state_dict"])
        ema_model.load_state_dict(ckpt_state["ema_model_state_dict"])
        optimizer.load_state_dict(ckpt_state["optimizer_state_dict"])
        scheduler.load_state_dict(ckpt_state["scheduler_state_dict"])
        best_score = float(ckpt_state["best_score"])
        best_epoch = int(ckpt_state["best_epoch"])
        epochs_no_improve = int(ckpt_state["epochs_no_improve"])
        history = list(ckpt_state["history"])
        global_step = int(ckpt_state["global_step"])
        start_epoch = int(ckpt_state["epoch"]) + 1
        torch.set_rng_state(ckpt_state["rng_states"]["torch"])
        np.random.set_state(ckpt_state["rng_states"]["numpy"])
        rng.setstate(ckpt_state["rng_states"]["python"])
        print(
            f"[RECOVERY_OK] Resumed from verified {ckpt_path.name} (sha256={ckpt_digest[:12]}...) "
            f"at Epoch {start_epoch}/{args.epochs} (best_epoch={best_epoch}, best_score={best_score:.4f})",
            flush=True,
        )
    else:
        val_init = evaluate_batched_val(ema_model, val_stack, sigmas=(0, 15, 25, 50))
        print("Initial (scratch) val:", {k: (round(v[0], 2), round(v[1], 4)) for k, v in val_init.items()}, flush=True)

    t_train0 = time.time()
    n_bank, bs, ema_decay = train_bank.shape[0], args.batch_size, 0.990
    train_cfg = {
        "epochs": args.epochs,
        "steps_per_epoch": args.steps_per_epoch,
        "batch_size": args.batch_size,
        "patch_size": args.patch_size,
        "lr": args.lr,
        "nc": 64,
        "nb": 17,
    }

    for epoch in range(start_epoch, args.epochs + 1):
        model.train()
        ep_loss = 0.0
        t_ep0 = time.time()
        for _ in range(args.steps_per_epoch):
            idxs = np.random.randint(0, n_bank, size=bs)
            batch_np = train_bank[idxs].copy()
            for b in range(bs):
                k = rng.randint(0, 3)
                if k:
                    batch_np[b] = np.rot90(batch_np[b], k)
                if rng.random() < 0.5:
                    batch_np[b] = np.fliplr(batch_np[b])

            sigmas_b = np.array([rng.choice(sigma_choices) / 255.0 for _ in range(bs)], dtype=np.float32)[:, None, None]
            noisy_np = np.clip(batch_np + np.random.normal(0.0, 1.0, size=batch_np.shape).astype(np.float32) * sigmas_b, 0.0, 1.0)
            clean_t = torch.from_numpy(batch_np[:, None, :, :]).to(memory_format=torch.channels_last)
            noisy_t = torch.from_numpy(noisy_np[:, None, :, :]).to(memory_format=torch.channels_last)

            optimizer.zero_grad(set_to_none=True)
            pred = model(noisy_t)
            diff = pred - clean_t
            loss = 0.55 * torch.mean(torch.sqrt(diff * diff + 1e-6)) + 0.35 * torch.mean(diff * diff) + 0.10 * gradient_loss(pred, clean_t)
            loss.backward()
            torch.nn.utils.clip_grad_norm_(model.parameters(), 1.0)
            optimizer.step()
            scheduler.step()
            global_step += 1

            with torch.no_grad():
                for p_ema, p_cur in zip(ema_model.parameters(), model.parameters()):
                    p_ema.mul_(ema_decay).add_(p_cur, alpha=1.0 - ema_decay)
                for b_ema, b_cur in zip(ema_model.buffers(), model.buffers()):
                    b_ema.copy_(b_cur)
            ep_loss += float(loss.item())

        ep_loss /= args.steps_per_epoch
        ep_sec = time.time() - t_ep0

        improved = False
        val_summary = None
        if epoch % 2 == 0 or epoch == 1 or epoch == args.epochs:
            val_res = evaluate_batched_val(ema_model, val_stack, sigmas=(0, 15, 25, 50))
            avg_noisy_psnr = (val_res[15][0] + val_res[25][0] + val_res[50][0]) / 3.0
            avg_noisy_ssim = (val_res[15][1] + val_res[25][1] + val_res[50][1]) / 3.0
            score = avg_noisy_psnr + 8.0 * avg_noisy_ssim + 0.04 * min(val_res[0][0], 45.0)
            improved = score > best_score + 1e-4
            if improved:
                best_score, best_epoch, epochs_no_improve = score, epoch, 0
                torch.save(ema_model.state_dict(), out_dir / "best_dncnn_ema.pt")
            else:
                epochs_no_improve += 2

            val_summary = {str(k): {"psnr": round(v[0], 4), "ssim": round(v[1], 5)} for k, v in val_res.items()}
            print(
                f"Epoch {epoch:03d}/{args.epochs} ({ep_sec:.1f}s) loss={ep_loss:.5f} lr={optimizer.param_groups[0]['lr']:.2e} | "
                f"s0={val_res[0][0]:.2f}dB s15={val_res[15][0]:.2f}/{val_res[15][1]:.4f} "
                f"s25={val_res[25][0]:.2f}/{val_res[25][1]:.4f} s50={val_res[50][0]:.2f}/{val_res[50][1]:.4f} "
                f"{'[BEST]' if improved else f'(wait {epochs_no_improve}/{args.patience})'}",
                flush=True,
            )
            history.append({
                "epoch": epoch,
                "loss": round(ep_loss, 6),
                "val": val_summary,
                "best": improved,
            })
        else:
            print(f"Epoch {epoch:03d}/{args.epochs} ({ep_sec:.1f}s) loss={ep_loss:.5f} lr={optimizer.param_groups[0]['lr']:.2e} [CKPT_SAVED]", flush=True)

        # Save verified atomic checkpoint after EVERY epoch
        ckpt_state_out = {
            "schema_version": 1,
            "epoch": epoch,
            "global_step": global_step,
            "model_state_dict": model.state_dict(),
            "ema_model_state_dict": ema_model.state_dict(),
            "optimizer_state_dict": optimizer.state_dict(),
            "scheduler_state_dict": scheduler.state_dict(),
            "best_score": best_score,
            "best_epoch": best_epoch,
            "epochs_no_improve": epochs_no_improve,
            "history": history,
            "train_config": train_cfg,
            "val_summary": val_summary,
            "rng_states": {
                "torch": torch.get_rng_state(),
                "numpy": np.random.get_state(),
                "python": rng.getstate(),
            },
        }
        save_checkpoint_atomic(ckpt_dir, ckpt_state_out, is_best=improved)
        atomic_write_text(out_dir / "training_history.json", json.dumps(history, indent=2))

        if val_summary is not None and epochs_no_improve >= args.patience and epoch >= 50:
            print(f"Early stopping at epoch {epoch} (best epoch={best_epoch})", flush=True)
            break

        if args.max_seconds > 0 and epoch < args.epochs and (time.time() - t_train0) >= args.max_seconds:
            print(f"[CHUNK_SAVE_EXIT] Clean checkpoint saved at Epoch {epoch}/{args.epochs} after {time.time()-t_train0:.1f}s; exiting 0 for automatic resume.", flush=True)
            return

    print(f"Training completed in {(time.time() - t_train0)/60.0:.2f} min. Best epoch={best_epoch}", flush=True)

    best_model = DnCNN17(in_nc=1, out_nc=1, nc=64, nb=17)
    best_ckpt = ckpt_dir / "best_checkpoint.pt"
    if best_ckpt.exists() and (ckpt_dir / "best_checkpoint.pt.sha256").exists():
        _, _, best_state, _ = load_latest_valid_checkpoint(ckpt_dir)
        best_sd_path = best_ckpt
        best_loaded, _ = verify_and_load_checkpoint(best_ckpt, ckpt_dir / "best_checkpoint.pt.sha256")
        best_model.load_state_dict(best_loaded["ema_model_state_dict"])
    else:
        best_model.load_state_dict(torch.load(out_dir / "best_dncnn_ema.pt", map_location="cpu"))
    best_model.eval()
    fused_model = fuse_dncnn_for_inference(best_model)

    probe_x = torch.rand(1, 1, 256, 256)
    with torch.no_grad():
        fused_out = fused_model(probe_x)
    onnx_path = out_dir / "dncnn-clearkit-v1.onnx"
    onnx_tmp = out_dir / "dncnn-clearkit-v1.onnx.tmp"
    torch.onnx.export(
        fused_model, probe_x, str(onnx_tmp),
        export_params=True, opset_version=17, do_constant_folding=True,
        input_names=["image"], output_names=["denoised_image"], dynamo=False,
    )
    os.replace(onnx_tmp, onnx_path)
    onnx.checker.check_model(onnx.load(str(onnx_path)))
    ort_out = ort.InferenceSession(str(onnx_path), providers=["CPUExecutionProvider"]).run(["denoised_image"], {"image": probe_x.numpy()})[0]
    print(f"Exported {onnx_path} ({onnx_path.stat().st_size} bytes) | ORT max_diff={float(np.max(np.abs(fused_out.numpy() - ort_out))):.3e}", flush=True)


if __name__ == "__main__":
    main()
