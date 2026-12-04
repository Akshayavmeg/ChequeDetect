# IDRBT field LOCALISATION results (112 original images)

Localisation only. No text accuracy, no fraud result, no accuracy claim. Thresholds fixed before the run: hit = detection with >=50% of its area in the GT box; IoU >=0.3 / >=0.5.

## hybrid

| Field | Hit rate (95% CI) | Mean coverage | Median coverage | Mean IoU | IoU>=0.3 | IoU>=0.5 |
|---|---|---|---|---|---|---|
| date | 112/112 = 100.0% (97%-100%) | 0.49 | 0.51 | 0.65 | 112/112 (100%) | 106/112 (95%) |
| amount | 110/112 = 98.2% (94%-100%) | 0.41 | 0.40 | 0.47 | 96/112 (86%) | 47/112 (42%) |
| ifsc | 112/112 = 100.0% (97%-100%) | 0.49 | 0.49 | 0.48 | 111/112 (99%) | 40/112 (36%) |
| acno | 112/112 = 100.0% (97%-100%) | 0.27 | 0.25 | 0.39 | 93/112 (83%) | 14/112 (12%) |
| sign | 112/112 = 100.0% (97%-100%) | 0.32 | 0.25 | 0.44 | 66/112 (59%) | 55/112 (49%) |
| name | 112/112 = 100.0% (97%-100%) | 0.39 | 0.38 | 0.75 | 112/112 (100%) | 110/112 (98%) |

Cheques with all 5 text fields hit: 110/112; all 6 fields hit: 110/112; all 5 text fields IoU>=0.5: 3/112; all 6 IoU>=0.5: 2/112.
Latency/image s: mean 6.9, median 7.2, p95 11.28, max 12.96. Peak RSS 1633 MB, CPU cores used 1.92. Errors: 0.
Detections/image mean 35.8 (outside all GT boxes: 19.2); images with 0 detections: 0.

## standard

| Field | Hit rate (95% CI) | Mean coverage | Median coverage | Mean IoU | IoU>=0.3 | IoU>=0.5 |
|---|---|---|---|---|---|---|
| date | 112/112 = 100.0% (97%-100%) | 0.49 | 0.51 | 0.65 | 112/112 (100%) | 106/112 (95%) |
| amount | 110/112 = 98.2% (94%-100%) | 0.41 | 0.40 | 0.47 | 96/112 (86%) | 47/112 (42%) |
| ifsc | 112/112 = 100.0% (97%-100%) | 0.49 | 0.49 | 0.48 | 111/112 (99%) | 40/112 (36%) |
| acno | 112/112 = 100.0% (97%-100%) | 0.27 | 0.25 | 0.39 | 93/112 (83%) | 14/112 (12%) |
| sign | 112/112 = 100.0% (97%-100%) | 0.32 | 0.25 | 0.44 | 66/112 (59%) | 55/112 (49%) |
| name | 112/112 = 100.0% (97%-100%) | 0.39 | 0.38 | 0.75 | 112/112 (100%) | 110/112 (98%) |

Cheques with all 5 text fields hit: 110/112; all 6 fields hit: 110/112; all 5 text fields IoU>=0.5: 3/112; all 6 IoU>=0.5: 2/112.
Latency/image s: mean 9.92, median 9.23, p95 15.43, max 18.31. Peak RSS 1580 MB, CPU cores used 1.94. Errors: 0.
Detections/image mean 35.8 (outside all GT boxes: 19.2); images with 0 detections: 0.
