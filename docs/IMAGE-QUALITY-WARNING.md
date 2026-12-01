# Upload image-quality warning

When a JPEG or PNG is chosen on the Upload page, the browser measures it (a read-only decode) and shows a warning if it is low resolution and/or blurry. It never blocks, changes or re-encodes the upload: the original File is sent exactly as chosen. PDFs and files that cannot be decoded are not assessed (no warning). Nothing is sent anywhere for the check, and no backend, database or OCR change was made.

| Check | Measure | Warns when | Basis |
|---|---|---|---|
| Resolution | long side in pixels | below 1500 px (stronger below 1000 px) | The 112 approved IDRBT scans are 2365-2387 px wide with a median OCR text height of 49 px (about 2.05% of the width). The recogniser works best near 48 px; 1500 px is about 30 px text. A 692 px screenshot measured about 17 px. |
| Blur | variance of the Laplacian of the grayscale image at about 1200 px (exact block means, never upscaled) | below 465 | On the 112 sharp scans it ranged from 1163 to 4229; the threshold is 40% of the lowest, so none of them would warn. The browser code reproduces the Python reference to 6 decimals on test arrays. |
Resolution and blur are reported separately. Limits: a pale or low-contrast clean scan can score low on blur without being blurry (the message says so); the thresholds are reference points from one dataset, not a measured accuracy cut-off; blur sensitivity was tested on generic numeric patterns, not on altered cheque images.
Code: `frontend/src/lib/imageQuality.ts`; shown by `frontend/src/pages/UploadPage.tsx`.
