# OCR field highlighting on the cheque image

The "Cheque extraction" view shows the uploaded cheque image above the extracted-fields table and outlines each field whose location can be identified with certainty. The image is shown exactly as uploaded and is never modified; the outlines are a separate layer.

## What the OCR engine provides (and does not)
The OCR response has the field values and one box per text LINE (`regions`: page, text, confidence, `[x0,y0,x1,y1]` in pixels of the page image the engine read). It does NOT say which line a field came from, and it does not return polygons (only rectangles). A field is therefore located by finding its value in the text of those lines, with the same normalisation the extractor used (`frontend/src/lib/fieldLocator.ts` mirrors `ai-service/app/ocr/extract.py` and `rules.py`). The outline is the whole text line, so it can be wider than the value.

## Rules
- A field is outlined only when exactly one text line matches and its box is valid. Several matches, no match, or an invalid box: no outline, and the table says why. Nothing is estimated or placed by hand.
- Cheque number, IFSC, account number, payee, amount in figures and date are matched on their own normalised text. The amount in words is outlined only when the number-word lines reproduce the value exactly. The bank name (inferred, not read from one place) is outlined only if its name is printed in exactly one line.
- The extractor's page-position filters (for example the bottom band for the cheque number) are applied when the image size is known.
- Styles: light green fill with a darker green border = extracted; light amber with a dashed darker border = low reading confidence (below 90%, the AI service threshold); no outline = unavailable or location not identified.
- OCR reading confidence is shown only as reading confidence. It is not a fraud score and is never mixed with fraud or anomaly findings.

## Alignment, zoom, files
The outline layer is an SVG whose coordinate system is the image's own pixels (`viewBox = naturalWidth x naturalHeight`), stretched with the image. Zoom (50% to 300%, plus Fit) only changes the CSS width of the one wrapper that holds both layers, so the outlines cannot drift at any window size or zoom. JPEG EXIF rotation is consistent: the OCR engine and the browser both apply it. PDFs cannot be drawn with these coordinates without a PDF renderer (a new dependency), so a PDF shows the table and a clear explanation instead.

## Access
`GET /api/v1/cheques/{id}/image`: ADMIN and REVIEWER may view any cheque; an OPERATOR only a cheque they uploaded (403 `IMAGE_ACCESS_DENIED` otherwise). Every view is audited (`CHEQUE_IMAGE_VIEWED`) and so is a refused attempt (`CHEQUE_IMAGE_ACCESS_DENIED`). Responses are `no-store`, `nosniff` and `sandbox`. The fraud-evidence endpoints are unchanged: an OPERATOR still sees only the neutral referral status.

## Limitations
Without a field-to-line link from the engine, fields printed twice or inside a longer line may get no outline (ambiguous) or a wider box than the value. A tighter result needs the AI service to return the source line per field (a contract change, not done). The amount in figures and the date are often not extracted at all by the current engine, so they are shown as not available. Visual rendering in a real browser was not screenshot-tested here; alignment is guaranteed by construction and covered by unit tests.
