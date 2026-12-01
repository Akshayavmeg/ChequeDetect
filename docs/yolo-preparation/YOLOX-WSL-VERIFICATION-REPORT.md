# YOLOX-Nano runtime verification in WSL: report

Date: 2026-11-30 (evening, local time). **Result: the randomly initialised YOLOX-Nano model initialised and a CPU forward pass completed in WSL.** This is a technical smoke test only. **YOLO is not ready for cheque detection.** No weights were downloaded or loaded, no cheque image or dataset was read, nothing was trained, and no Windows security setting, Docker/Compose setting, application, database, Dual-OCR or M5-M9 component was changed.

## 1. Result summary
| Requirement | Result |
|---|---|
| WSL Ubuntu already installed and available | **Yes.** `Ubuntu` (WSL 2) existed, state "Stopped" at the start, and was started for this test; no new distribution was installed. `docker-desktop` was already running and was not touched |
| Separate Python 3.11/3.12 virtual environment in WSL | **Yes: Python 3.12.16** (see section 2 for how it was obtained) |
| Official YOLOX repository at the exact pinned commit | **Yes: `6ddff4824372906469a7fae2dc3206c7aa4bbaee`** (verified equal; working tree clean) |
| CPU-only Linux PyTorch | **Yes: `torch 2.15.0+cpu`, `torchvision 0.29.2+cpu`**; `torch.cuda.is_available()` = False, `torch.version.cuda` = None, 0 CUDA libraries in the environment |
| No pretrained weights | **Yes: none downloaded or loaded** (section 6) |
| `import torch` | **Verified** (1.65 s) |
| `import yolox` | **Verified** (version 0.3.0 from the pinned source) |
| YOLOX-Nano experiment configuration | **Verified**: `yolox.exp.default.yolox_nano.Exp` (depth 0.33, width 0.25, 80 default classes, input 416 x 416) |
| Randomly initialised Nano model | **Verified**: class `YOLOX`, built in 0.03 s with seed 0, no checkpoint read |
| Model parameter count | **912,159 (0.912 M)**, all trainable (matches the published 0.91 M) |
| One CPU forward pass, small dummy tensor | **Verified**: blank tensor `(1,3,128,128)` -> output `(1,336,85)`, all values finite; also `(1,3,416,416)` -> `(1,3549,85)`, finite |
| Execution time, RAM, package versions | Recorded (sections 3-4) |
| `pip check` | **Clean** ("No broken requirements found"); optional dependencies listed separately (section 5) |
| Windows environment intact | **Yes** (the Windows venv, clone and report are unchanged except one factual correction, section 7) |
The forward pass used a **blank tensor**, so it proves only that the architecture builds and runs on this CPU. It says nothing about detection ability.

## 2. How the environment was created (and the deviations from your instructions)
Everything is under the WSL user's home (`~/yolox-wsl`, outside the Windows project and OneDrive), user-level only, **no `sudo`, no system packages**.
- The distribution is **Ubuntu 26.04 LTS** whose only Python is **3.14.4**, with no pip, no `ensurepip`, no `uv`, no compiler and no passwordless sudo. Python 3.11/3.12 was therefore **not available**. To obtain 3.12 without touching the system I bootstrapped pip (official `get-pip.py` from bootstrap.pypa.io) and `uv 0.13.10` (from PyPI) in a throwaway venv (`~/yolox-wsl/_bootstrap`, 55 MB), then let `uv` download a standalone **CPython 3.12.16** build (33 MB, stored under `~/.local/share/uv`, 111 MB) and create the venv `~/yolox-wsl/venv-yolox-nano-smoke` (1.2 GB) with pip. This is a deviation from "use the existing Python" and adds a downloaded third-party Python build and the `uv` tool; both live only in the user's home and can be deleted.
- **`opencv-python-headless` 5.1.0.95 instead of `opencv-python`:** the full wheel needs the system library `libGL`, which cannot be installed without sudo. The headless build has no GUI code and the same declared Apache-2.0 licence.
- **`packaging` 26.4 added:** `yolox/utils/mlflow_logger.py` imports it but upstream's `requirements.txt` does not declare it (the first run failed with `ModuleNotFoundError: No module named 'packaging'`). One extra dependency, declared licence "Apache-2.0 OR BSD-2-Clause".
- **No `pip install -e`:** on Linux `setup.py` compiles a C++ evaluation op, which needs `g++` (absent) and is used only for fast COCO evaluation. Instead a path file `yolox_pinned_source.pth` in the venv points at the pinned clone. Consequence: `yolox` is importable and `get_exp("yolox-nano")` works, but it is not registered as an installed pip distribution (this is why `pip check` is clean here but listed 5 unmet requirements in the Windows environment).
- Only a minimal set of the upstream requirements was installed (section 5 lists the rest).

## 3. Timing and RAM (CPU, 2 threads)
| Measure | Value |
|---|---|
| `import torch` | 1.65 s |
| Model initialisation (random weights) | 0.03 s |
| Forward pass `(1,3,128,128)`: first call, next three | 0.017 s; 0.008 / 0.011 / 0.010 s |
| Forward pass `(1,3,416,416)`: first call, next three | 0.074 s; 0.053 / 0.059 / 0.041 s |
| Whole verification script | 4.2 s (wall clock 5.4 s incl. start-up) |
| Python process RSS: start / after torch / after model / end | 15 / 223 / 334 / 369 MB |
| **Peak process memory** | **375 MB** (`getrusage`); 384 MB (`/usr/bin/time`) |
| WSL VM memory before / after the test | used 2765 -> 2775 MB, available about 5.0 GB |
| Windows available RAM | 2.69 GB before the test, 2.11 GB after. During the earlier setup (torch download and install) it **dipped to 0.44 GB** for a short time because the WSL VM cached the downloads, then recovered to above 1 GB. The Docker containers stayed healthy throughout |
Timings are for a randomly initialised model on a blank tensor on this i5-1334U; they are **not** a detection-latency estimate.

## 4. Exact versions
- OS: Ubuntu 26.04 LTS, kernel 6.18.33.2-microsoft-standard-WSL2, glibc 2.43. Python (venv): **3.12.16** (uv-managed standalone build); bootstrap interpreter 3.14.4 (system) used only to create the bootstrap venv.
- Packages (`pip freeze`): filelock 4.2.4, fsspec 2026.9.0, Jinja2 3.1.6, loguru 0.8.0, MarkupSafe 3.0.3, mpmath 1.3.0, networkx 3.7, numpy 2.5.4, opencv-python-headless 5.1.0.95, packaging 26.4, pillow 13.0.0, psutil 7.2.2, setuptools 78.1.0, sympy 1.14.0, tabulate 0.10.0, thop 0.1.1.post2209072238, torch 2.15.0+cpu, torchvision 0.29.2+cpu, tqdm 4.70.1, typing_extensions 4.16.0 (pip 26.3 in the venv). YOLOX 0.3.0 at commit `6ddff4824372906469a7fae2dc3206c7aa4bbaee` (commit date 2025-06-08, "fix: typo in index.rst (#1804)").
- Environment path: `~/yolox-wsl/venv-yolox-nano-smoke` (WSL); source `~/yolox-wsl/src/YOLOX`. Scripts and logs are in `C:\Users\aksha\yolox-src\wsl\` (`setup.sh`, `verify_wsl.py`, `final_run.sh`, `final.log`, `verify_result.json`).

## 5. `pip check` and optional dependencies (kept separate)
- `pip check`: **No broken requirements found.**
- **Optional dependencies from upstream `requirements.txt` that were NOT installed** (training, evaluation, export only): `ninja`, `tensorboard`, `pycocotools>=2.0.2`, `onnx>=1.13.0`, `onnx-simplifier==0.4.10`. Their licences are not recorded here. Also not built: the optional C++ COCO-evaluation op (needs `g++`).
- Not needed for this test but declared upstream and installed: `thop`, `tabulate`, `tqdm`, `loguru`, `psutil`, `numpy`, `torch`, `torchvision`, an OpenCV build.

## 6. Weights
**None.** The repository has no weight file; the environment contains no model checkpoint (the only matches for weight-like extensions are two Python path files, `distutils-precedence.pth` and `yolox_pinned_source.pth`, and one PyTorch internal test artifact `torch/bin/test_interpreter_async.pt` that ships inside the official `torch` wheel); there is no PyTorch hub cache. The model was built with random weights only. **Pretrained-weight licensing remains unresolved (B8).**

## 7. Licence notes for review (declared metadata, not legal advice)
- `LICENSE` is the Apache-2.0 text. **Canonical content SHA-256 `0ec3668d3274bcf29e8a29e9576d5a2cd96fc78d3c5bec4387355a796e5d9088`** (the git blob at the pinned commit; identical in the WSL working copy). *Correction:* the Windows report listed `85bc3554...` for that clone's working copy; that clone has `core.autocrlf=true`, so the file on disk was converted to CRLF line endings and hashes differently. The git-blob content hash is the one to cite. No NOTICE or third-party notice file exists in the repository.
- Dependency licences (declared): see the table in `YOLOX-INSTALLATION-REPORT.md` section 5; additions here: `opencv-python-headless` Apache 2.0 (bundled third-party libraries not reviewed), `packaging` Apache-2.0 OR BSD-2-Clause. `tqdm` (MPL-2.0 AND MIT) and the bundled components in the `torch` and OpenCV wheels still need counsel's review.
- **B6 (code provenance), B7 (dependencies) and B8 (weights) remain unresolved**; YOLOX stays described as unreviewed, not licence-clean.

## 8. What remains pending
Counsel's reviews (B6-B8); the optional training/export dependencies and the C++ evaluation op, only if training is ever approved; the Windows-side PyTorch block (B27) is unchanged and not needed for WSL work; every later step of the YOLO plan (annotation by humans, data collection, training, independent evaluation) is unstarted. **No claim is made that YOLO or YOLOX-Nano can detect cheque fields.**

## 9. Clean-up if you want it removed
Delete `~/yolox-wsl` and `~/.local/share/uv` inside Ubuntu (nothing else was created outside them). Nothing system-wide was installed. Windows files `C:\Users\aksha\yolox-src\wsl\` and the earlier Windows venv are separate and unchanged.
