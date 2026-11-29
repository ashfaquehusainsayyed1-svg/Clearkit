# Third-Party AI Model Licenses

This document records the verified model-weight provenance and required license notices for the DnCNN and Real-ESRGAN models bundled in this Android application. Standalone copies of each notice are also provided in `LICENSE-DNCNN.txt` and `LICENSE-REALESRGAN.txt`.

---

## 1. DnCNN (`dncnn.onnx`)

- **Bundled File:**
  - `app/src/main/assets/ai_models/denoise/dncnn.onnx`
    - SHA-256: `a27a3212f4583c19441b538820e5c00523cd080934fb289d0db2e9972d54d588`
- **Verified Original Checkpoint:**
  - `cszn/KAIR` `dncnn_25.pth` (`https://github.com/cszn/KAIR/releases/download/v1.0/dncnn_25.pth`)
  - Official SHA-256: `0451a70de9b672ae037270498fbb1c17a1c1c4403785df586ff65df5b858e5b0`
- **Verification Status:** `WEIGHTS VERIFIED` — All 34/34 tensors (`555,137` FP32 parameters) verified against original `cszn/KAIR` `DnCNN` (`(1, 1, 64, 64)` `max_abs_diff = 5.960464e-07`, opset 17 FP32 single file, `0` Qualcomm/aihub/qairt strings).
- **Provenance Note:** Exported locally from KAIR dncnn_25.pth (MIT), no Qualcomm AI Hub artifact used.

### License Text (MIT License)

```text
MIT License

Copyright (c) 2019 Kai Zhang

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

---

## 2. Real-ESRGAN (`realesr_general_x4v3.onnx`)

- **Bundled File:**
  - `app/src/main/assets/ai_models/realesrgan/realesr_general_x4v3.onnx`
    - SHA-256: `3b55a4d0ce37e1812d5306911890cd0b1f174a4adcb7bdd4ed6a6f6318b14be1`
- **Verified Original Checkpoint:**
  - `xinntao/Real-ESRGAN` `v0.2.5.0/realesr-general-x4v3.pth` (`https://github.com/xinntao/Real-ESRGAN/releases/download/v0.2.5.0/realesr-general-x4v3.pth`)
  - Official SHA-256: `8dc7edb9ac80ccdc30c3a5dca6616509367f05fbc184ad95b731f05bece96292`
- **Verification Status:** `WEIGHTS VERIFIED` — All 101/101 tensors (`1,213,296 / 1,213,296` parameters) match bit-for-bit after IEEE-754 FP16 rounding with `min_positive_val=1e-7` clamping (`0` remaining mismatches).

### License Text (BSD 3-Clause License)

```text
BSD 3-Clause License

Copyright (c) 2021, Xintao Wang
All rights reserved.

Redistribution and use in source and binary forms, with or without
modification, are permitted provided that the following conditions are met:

1. Redistributions of source code must retain the above copyright notice, this
   list of conditions and the following disclaimer.

2. Redistributions in binary form must reproduce the above copyright notice,
   this list of conditions and the following disclaimer in the documentation
   and/or other materials provided with the distribution.

3. Neither the name of the copyright holder nor the names of its
   contributors may be used to endorse or promote products derived from
   this software without specific prior written permission.

THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE LIABLE
FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL
DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR
SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER
CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY,
OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE
OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
```
