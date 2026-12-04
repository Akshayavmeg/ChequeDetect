# trocr-poc: isolated feasibility check of handwriting recognisers

Not part of docker-compose, not used by the app or the production AI service, no cheque data, no training or fine-tuning. Models live OUTSIDE OneDrive (`C:\Users\aksha\datasets\trocr-poc-models`, mounted read-only). Every measurement ran in a fresh offline container (`--network none`), capped at the production AI container's 3 GB (no swap), 2 CPU threads.
**What this measures:** can each model be obtained legitimately, loaded and run here, and at what memory and time cost. **What it does NOT measure:** handwriting accuracy. The test crops are generic phrases rendered at run time in handwriting-STYLE fonts (SIL OFL), not real handwriting and not cheques; the "CER" column is a smoke test only. Accuracy on cheque handwriting has not been evaluated and must wait for the human-verified ground truth.

## Sources, licences, hashes (checked before download; files pinned to the commit below)
| Candidate | Official repo | Licence | Commit | Large file SHA-256 (equals the repository's published value) |
|---|---|---|---|---|
| TrOCR handwritten (1) | microsoft/trocr-base-handwritten | MIT | eaacaf452b06415df8f10bb6fad3a4c11e609406 | model.safetensors 25a40cddc7e6120140a3d5b9e3dd3878a92ada7b4f312953ab22edc19c2a5acc (1333 MB) |
| PaddleOCR English mobile rec (2) | PaddlePaddle/en_PP-OCRv5_mobile_rec | Apache-2.0 | 267c36e24c331595590fe7bd72bde2436fd286f2 | inference.pdiparams 3ec8a97ed6cefe8568d3e2ee90bb193299b566a7661aa4fd52d224b96b59f66b (7.8 MB) |
| PaddleOCR server rec (3) | PaddlePaddle/PP-OCRv5_server_rec | Apache-2.0 | b26c3587fda8da3c8ec0ce357214b4d661ff1558 | inference.pdiparams 63853f062a5f4089befc16f565a68277618e0da5cb45468b49d11079de0ada77 (84.4 MB) |
Hashes of every downloaded file: `results/MANIFEST.sha256`, `results/download_report.json`. Only the safetensors weights of TrOCR were fetched (the duplicate pytorch_model.bin was skipped).
**Candidate (3) substitution:** there is no `en_PP-OCRv5_server_rec` (the official repository does not exist). The closest server recogniser is the general `PP-OCRv5_server_rec` (Chinese/English/Japanese/Pinyin), which is what was tested.

## Dependencies the production service does NOT have
TrOCR needs torch 2.5.1 (CPU; the package alone is 698 MB installed), transformers 4.46.3, tokenizers, safetensors, sentencepiece. The Paddle candidates need nothing beyond what the production AI service already has.

## Results (generic crops, n = 15, 2 threads, 3 GB cap)
| Model | Load | RSS after load | PEAK RSS | Per crop (mean / max) | Notes |
|---|---|---|---|---|---|
| TrOCR fp32, greedy | 19-53 s | 1.66 GB | **2.92 GB** (cap 3.07) | 4.8 s / 8.2 s | 334 M parameters |
| TrOCR fp32, beam 4 | same | same | same | 13.2 s / 17.7 s | 4 threads: no faster (16.2 s) |
| TrOCR int8 dynamic quantisation | 47 s | 2.1 GB | 2.95 GB | 3.9 s greedy / 9.7 s beam | generic-text CER rose from 0.01 to 0.27-0.32: not usable |
| PaddleOCR mobile rec (current production recogniser) | 10.6 s | 0.46 GB | 0.50 GB | 0.20 s / 0.26 s | baseline |
| PaddleOCR English mobile rec | 3.3 s | 0.45 GB | 0.47 GB | 0.24 s / 0.38 s | |
| PaddleOCR server rec | 4.6 s | 0.53 GB | 0.57 GB | 0.31 s / 0.38 s | |
TrOCR's peak is at model load (two copies briefly); it fits the 3 GB cap but only just, so it cannot share a container with the current OCR (about 1.6 GB peak). At 4-6 handwritten crops per cheque, TrOCR greedy alone costs about 20-30 s and beam search 50-80 s on this CPU, on top of the 13-17 s the page-level OCR already takes: it does not fit a 30 s target here without a faster machine or GPU.

Reproduce: `docker build -t massmutual-trocr-poc .`, `python scripts/fetch_models.py` inside it (network on, once), then `sh scripts/run_bench.sh`.
