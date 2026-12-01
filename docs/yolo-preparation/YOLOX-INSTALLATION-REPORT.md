# YOLOX-Nano isolated technical installation: report

Date: 2026-11-30 / 2026-12-01 (the Windows event log is in local time, UTC+05:30). **YOLO is not ready for cheque detection.** This was a technical installation check only. Nothing was trained, no cheque image or dataset was read, no model weights were downloaded, and the running application, Dual-OCR, M5-M9, the database, Docker containers and feature flags were not touched.

## 1. Status at a glance
| Stage | Result |
|---|---|
| Source cloned and pinned | **Done**: official repository, commit recorded (section 2) |
| Isolated environment created | **Done** (section 3) |
| CPU-only PyTorch **installed** | **Done**: `torch 2.15.0+cpu`, `torchvision 0.29.2+cpu` for Python 3.14 |
| YOLOX package and minimal dependencies **installed** | **Done** (editable install, `--no-deps`, then six small runtime dependencies) |
| `import yolox` (top-level package) | **Verified**: `yolox 0.3.0` |
| `import torch` | **FAILED: blocked by the operating system** (section 4) |
| YOLOX-Nano experiment configuration import | **Not verified**: needs PyTorch |
| Model initialisation with random weights | **Not verified**: needs PyTorch |
| One CPU forward pass | **Not verified**: needs PyTorch (resources would have permitted it) |
| Model parameter count | **Not measured.** Published figure only: 0.91 M parameters, 1.08 GFLOPs at 416 (upstream README, previously read) |
| `pip check` | **Not clean**: 5 unmet requirements by design (section 3) |
| Pretrained-weight licensing | **Still unresolved** (no weights were downloaded) |
| Ready for cheque detection | **No** |

## 2. Source and pinned commit
- Repository: `https://github.com/Megvii-BaseDetection/YOLOX.git`, cloned to `C:\Users\aksha\yolox-src\YOLOX` (outside OneDrive and outside the project; 14 MB).
- **Pinned commit: `6ddff4824372906469a7fae2dc3206c7aa4bbaee`** (branch `main`, `git describe` = `0.3.0-38-g6ddff48`, committed 2025-06-08, subject "fix: typo in index.rst (#1804)"). The working tree is clean.
- Licence file: `LICENSE`, Apache License 2.0 text, **working-copy SHA-256 `85bc35545ccf04bdf4c46b77b1622f27182d84d274a87cedb5016a1516e65dee`**. *Correction (2026-11-30, WSL verification):* this Windows clone has `core.autocrlf=true`, so the working-copy file has CRLF line endings. The canonical git-blob content hash is **`0ec3668d3274bcf29e8a29e9576d5a2cd96fc78d3c5bec4387355a796e5d9088`** (see `YOLOX-WSL-VERIFICATION-REPORT.md`). The licence file was read for the first time here; earlier research could not read it. The repository has **no NOTICE file or third-party notice file**. Source headers read: `Copyright (c) Megvii, Inc. and its affiliates`. The licence text and headers were preserved unmodified.
- During cloning git printed path warnings for two Java demo files whose names differ only by case (they collide on Windows). No YOLOX source file used here is affected.

## 3. Environment
- Path: **`C:\Users\aksha\venvs\yolox-nano-smoke`** (904 MB), created from `C:\Users\aksha\AppData\Local\Python\pythoncore-3.14-64\python.exe`, **Python 3.14.3**, pip 25.3. It is completely separate from the application's `ai-service\.venv`, which was not used or modified. No requirements file in the project was changed.
- PyTorch came from the official PyTorch CPU wheel index (`https://download.pytorch.org/whl/cpu`): packages only, **no model weights**. Install time for PyTorch, torchvision and their dependencies: about 110 s.
- **Exact installed versions** (`pip freeze`): colorama 0.4.6, filelock 4.2.4, fsspec 2026.9.0, Jinja2 3.1.6, loguru 0.8.0, MarkupSafe 3.0.3, mpmath 1.3.0, networkx 3.7, numpy 2.5.4, opencv-python 5.1.0.95, pillow 13.0.0, psutil 7.2.2, setuptools 78.1.0, sympy 1.14.0, tabulate 0.10.0, thop 0.1.1.post2209072238, torch 2.15.0+cpu, torchvision 0.29.2+cpu, tqdm 4.70.1, typing_extensions 4.16.0, win32_setctime 1.2.1, and the editable `yolox 0.3.0` at the commit above.
- Minimal dependencies: the editable install used `--no-deps`. From the upstream `requirements.txt` I installed only what import and model initialisation need (numpy, torch, torchvision, opencv-python, loguru, tqdm, thop, tabulate, psutil). **Not installed** (training, evaluation and export only): `ninja`, `tensorboard`, `pycocotools`, `onnx`, `onnx-simplifier`. `pip check` therefore reports exactly these 5 as unmet. It reports nothing else.
- On Windows `setup.py` compiles no extension (the pre-compiled op is built only on Linux), so no C++ compiler was needed.
- Weight files: **none**. The repository contains 0 weight-like files; the only `.pth` files in the environment are two Python path-configuration files (`distutils-precedence.pth`, `__editable__.yolox-0.3.0.pth`); there is no PyTorch hub cache.

## 3a. Verification results
| Check | Command / what ran | Result |
|---|---|---|
| Python version | `python` in the venv | 3.14.3 |
| `import numpy`, `cv2` (5.1.0), `PIL`, `loguru`, `tqdm`, `tabulate`, `psutil`, `sympy` | each imported in the venv | all succeed |
| `import yolox` | | succeeds (0.3.0) |
| `import torch`, `import thop` (imports torch) | | **fail** with `OSError: [WinError 4551] An Application Control policy has blocked this file. Error loading ...\torch\lib\torch_python.dll or one of its dependencies` |
| `get_exp("yolox-nano")`, `exp.get_model()`, forward pass | `verify_install.py` | **not reached** (needs torch). The script is saved at `C:\Users\aksha\yolox-src\verify_install.py` and is ready to run once PyTorch can load |
| `pip check` | | 5 unmet requirements (the deliberately skipped training/export packages); no conflicts |
Execution time of the smoke test: **none** (not reached). Available RAM at the attempt was about 2.5 GB, which would have sufficed for a 0.9 M-parameter forward pass (well under 1 GB). Disk: 138 GB free.

## 4. The blocker: Windows Application Control
- **What happens:** Windows Code Integrity refuses to load `torch_python.dll`. Event log entries (ids 3077 and 3033, Microsoft-Windows-CodeIntegrity/Operational, 2026-11-30 23:53 and 2026-12-01 00:01) say the file "did not meet the Enterprise signing level requirements or violated code integrity policy (Policy ID: {0283ac0f-fff1-49ae-ada1-8a933130cad6})". My reading of that policy id is the Smart App Control policy, and the registry value `VerifiedAndReputablePolicyState` is `1` (I believe: enforcing; **unverified** reading). The same block would apply to any unsigned or low-reputation native library from the PyTorch wheel.
- **What I did not do:** I did not try to bypass the control: no disabling of Smart App Control or Application Control, no policy edits, no unblocking, re-signing or relocating of files, and no alternative runtime. Disabling Smart App Control is a security decision for the machine owner and the company's IT/security team (on Windows 11 it also cannot normally be turned back on without reinstalling).
- **Options for you** (none attempted): (1) ask IT/security whether PyTorch from the official wheel can be allow-listed on this workstation; (2) run the smoke test where the policy does not apply, for example in a Linux container or WSL, which needs separate approval because Docker changes were prohibited here; (3) a different, signed runtime (for example ONNX Runtime, which is Microsoft-signed, can run an exported model, but exporting and training still need PyTorch somewhere).

## 5. Dependency licence record for review (declared package metadata, not legal advice)
| Package | Version | Declared licence |
|---|---|---|
| yolox | 0.3.0 (commit `6ddff48`) | Apache-2.0 (LICENSE file read; package classifier "Apache Software License") |
| torch | 2.15.0+cpu | Composite expression starting "Apache-2.0 AND Apache-2.0 WITH LLVM-exception AND BSD-2-C..." (bundles many third-party components: **review needed**) |
| torchvision | 0.29.2+cpu | BSD |
| numpy | 2.5.4 | BSD-3-Clause AND 0BSD AND MIT AND Zlib AND CC0-1.0 |
| opencv-python | 5.1.0.95 | Apache 2.0 (the wheel's bundled third-party libraries, for example media codecs, are **not** reviewed) |
| tqdm | 4.70.1 | **MPL-2.0 AND MIT** (weak, file-level copyleft: flag for counsel) |
| pillow | 13.0.0 | MIT-CMU |
| thop | 0.1.1.post2209072238 | MIT |
| loguru | 0.8.0 | MIT |
| tabulate | 0.10.0 | MIT |
| psutil | 7.2.2 | BSD-3-Clause |
| sympy | 1.14.0 | BSD |
| networkx 3.7, MarkupSafe 3.0.3, fsspec 2026.9.0 | | BSD-3-Clause |
| Jinja2 3.1.6, colorama 0.4.6, mpmath 1.3.0 | | BSD |
| filelock 4.2.4, win32_setctime 1.2.1, setuptools 78.1.0 | | MIT |
| typing_extensions | 4.16.0 | PSF-2.0 |
Upstream `requirements.txt` (now read) also lists `ninja`, `tensorboard`, `pycocotools>=2.0.2`, `onnx>=1.13.0` and `onnx-simplifier==0.4.10`, which were **not** installed and whose licences are **not** recorded here.

## 6. Notes relevant to the unresolved legal items (facts only)
- **B6, code provenance (GPL-3.0 allegation, issue 765):** `git log` shows commit `a5f629a` "remove yolov5 codes with new hsv aug and new random affine transform (#781)". In the pinned `yolox/data/data_augment.py`, `box_candidates` and `random_perspective` are **absent**; `augment_hsv` **is present** (it has no third-party notice in the header). One source comment says "C3 in yolov5" (`yolox/models/network_blocks.py`, a class docstring). Whether the remaining code is derived from GPL-3.0 code is a **question for counsel**; this check does not answer it.
- **B7, dependencies:** the metadata above is recorded for review; none is cleared, and torch and opencv-python bundle further components.
- **B8, pretrained weights:** **still unresolved.** No official weights were downloaded or referenced; no weight file exists on disk.
- **Environment note:** YOLOX is installed under an explicit instruction for a technical check. It remains described as **unreviewed**, not licence-clean.

## 7. Still pending
1. A way to load PyTorch on this workstation (or an approved alternative environment), decided by IT/security: **new item B27 in the decision table**.
2. Then: `get_exp("yolox-nano")` import, random-weight initialisation, parameter count (published: 0.91 M), one CPU forward pass, and timing, using `verify_install.py`.
3. Counsel's reviews of code provenance, dependencies and weights (B6-B8), and the optional installation of the five training/evaluation/export packages only if training is ever approved.
4. Everything else in the YOLO plan (annotation, data collection, training, evaluation) is unchanged and unstarted.
