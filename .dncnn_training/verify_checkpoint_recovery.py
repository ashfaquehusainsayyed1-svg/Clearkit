import json
import os
import random
import shutil
import tempfile
from pathlib import Path

import numpy as np
import torch

from train_dncnn_cleanroom import (
    DnCNN17,
    load_latest_valid_checkpoint,
    save_checkpoint_atomic,
)


def make_state(model, ema, opt, sched, epoch, step, best_score, best_epoch, history, rng):
    return {
        "schema_version": 1,
        "epoch": epoch,
        "global_step": step,
        "model_state_dict": model.state_dict(),
        "ema_model_state_dict": ema.state_dict(),
        "optimizer_state_dict": opt.state_dict(),
        "scheduler_state_dict": sched.state_dict(),
        "best_score": best_score,
        "best_epoch": best_epoch,
        "epochs_no_improve": 0,
        "history": history,
        "train_config": {"epochs": 60, "steps_per_epoch": 22, "batch_size": 32, "patch_size": 40},
        "val_summary": {"25": {"psnr": 28.0, "ssim": 0.80}},
        "rng_states": {
            "torch": torch.get_rng_state(),
            "numpy": np.random.get_state(),
            "python": rng.getstate(),
        },
    }


def main():
    tmp_dir = Path(tempfile.mkdtemp(prefix="dncnn_ckpt_test_"))
    try:
        torch.manual_seed(77)
        np.random.seed(77)
        rng = random.Random(77)

        model = DnCNN17(1, 1, 64, 17)
        ema = DnCNN17(1, 1, 64, 17)
        opt = torch.optim.AdamW(model.parameters(), lr=1.5e-3)
        sched = torch.optim.lr_scheduler.LambdaLR(opt, lambda s: 1.0)

        # Simulate Epoch 1 step
        x = torch.rand(2, 1, 40, 40)
        y = torch.rand(2, 1, 40, 40)
        loss1 = torch.nn.functional.mse_loss(model(x), y)
        loss1.backward()
        opt.step()
        sched.step()
        opt.zero_grad()

        state1 = make_state(model, ema, opt, sched, epoch=1, step=22, best_score=25.5, best_epoch=1, history=[{"epoch": 1}], rng=rng)
        expected_rand_after_ep1 = (float(torch.rand(1).item()), float(np.random.rand()), rng.random())
        # Rewind RNGs back to state1 before saving
        torch.set_rng_state(state1["rng_states"]["torch"])
        np.random.set_state(state1["rng_states"]["numpy"])
        rng.setstate(state1["rng_states"]["python"])
        save_checkpoint_atomic(tmp_dir, state1, is_best=True)

        # Simulate Epoch 2 step
        loss2 = torch.nn.functional.mse_loss(model(x), y)
        loss2.backward()
        opt.step()
        sched.step()
        opt.zero_grad()

        state2 = make_state(model, ema, opt, sched, epoch=2, step=44, best_score=27.2, best_epoch=2, history=[{"epoch": 1}, {"epoch": 2}], rng=rng)
        save_checkpoint_atomic(tmp_dir, state2, is_best=True)

        # 1. Verify clean resume loads Epoch 2
        ckpt_path, digest, loaded2, errs = load_latest_valid_checkpoint(tmp_dir)
        assert ckpt_path.name == "checkpoint_latest.pt" and loaded2["epoch"] == 2 and not errs

        # 2. Simulate mid-write crash & corruption on latest checkpoint
        (tmp_dir / "checkpoint_latest.pt.tmp").write_bytes(b"corrupted incomplete write")
        with open(tmp_dir / "checkpoint_latest.pt", "r+b") as f:
            f.seek(128)
            f.write(b"\x00\xff\x00\xff\xde\xad\xbe\xef")

        fallback_path, fallback_digest, recovered, errs = load_latest_valid_checkpoint(tmp_dir)
        assert fallback_path.name == "checkpoint_prev.pt", f"Expected fallback to prev, got {fallback_path}"
        assert len(errs) == 1 and "checkpoint_latest.pt" in errs[0], f"Expected latest error recorded: {errs}"
        assert recovered["epoch"] == 1
        assert recovered["global_step"] == 22

        # 3. Verify restored RNG states match deterministically
        torch.set_rng_state(recovered["rng_states"]["torch"])
        np.random.set_state(recovered["rng_states"]["numpy"])
        rng_restored = random.Random()
        rng_restored.setstate(recovered["rng_states"]["python"])
        actual_rand = (float(torch.rand(1).item()), float(np.random.rand()), rng_restored.random())
        assert actual_rand == expected_rand_after_ep1, f"RNG mismatch: {actual_rand} != {expected_rand_after_ep1}"

        # 4. Verify model/optimizer/scheduler load cleanly and resume step succeeds
        model2 = DnCNN17(1, 1, 64, 17)
        opt2 = torch.optim.AdamW(model2.parameters(), lr=1.5e-3)
        sched2 = torch.optim.lr_scheduler.LambdaLR(opt2, lambda s: 1.0)
        model2.load_state_dict(recovered["model_state_dict"])
        opt2.load_state_dict(recovered["optimizer_state_dict"])
        sched2.load_state_dict(recovered["scheduler_state_dict"])
        loss_resumed = torch.nn.functional.mse_loss(model2(x), y)
        loss_resumed.backward()
        opt2.step()
        sched2.step()

        print(json.dumps({
            "recovery_test": "PASSED",
            "rejected_corrupt_latest": errs[0],
            "recovered_fallback": fallback_path.name,
            "recovered_epoch": recovered["epoch"],
            "rng_deterministic_match": True,
            "optimizer_scheduler_resume_ok": True,
        }, indent=2))
    finally:
        shutil.rmtree(tmp_dir, ignore_errors=True)


if __name__ == "__main__":
    main()
