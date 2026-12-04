"""DUALOCR-2 runner (frozen protocol: ocr-poc/results/dual_ocr_v2/PROTOCOL.md). Runs inside an offline experimental container, one run at a time.
HARDENED INPUTS: the container mounts ONLY the staged input folder /input (exactly the 82 development images, the frozen crops, crops manifest, B0 polygons and a staging manifest),
never the original dataset, the split, the annotations, the labels or the M3.8 outputs; the sealed 30 images are therefore not on its filesystem at all. It NEVER sees ground truth
(the /gt mount must be absent), writes raw OCR text ONLY to /raw (outside OneDrive, write-once) and numbers-only run summaries to /out. Modes:  selftest | dry [--load-models] | RA <S0|S1|S2> | RB <S0|S1|S2> | F <S0|S1|S3>
RA = recogniser-only on the frozen M3.8 annotated crops; RB = recogniser-only on the frozen M3.8 B0 polygons; F = full PaddleOCR pipeline per image.
`selftest` and `dry` perform NO OCR inference on any cheque image."""
import hashlib, json, os, resource, signal, sys, time
from pathlib import Path

PATHS = dict(inp=Path("/input"), raw=Path("/raw"), out=Path("/out"), v2=Path("/v2"), prod=Path("/w/prod"), en=Path("/w/en"), v6=Path("/w/v6"),
             scripts=Path("/poc/scripts"), svc=Path("/svc/app"), gt=Path("/gt"))
FORBIDDEN = ("/data", "/gt", "/split", "/m38", "/m38res", "/stage", "/ann")      # must not exist inside the OCR container
ALLOWED_TOP = {"300", "crops", "crops_manifest.json", "B_polygons.jsonl", "staging_manifest.json"}
TIMEOUT_S = 180
THREADS = 2
WARMUP_IMAGE, WARMUP_CROP = "Cheque 083660.tif", "083660_name.png"
# system -> detector (model name, dir) and recogniser (model name, dir); S2 has no detector of its own (it reads the saved v5 polygons)
SYS = {
    "S0": dict(det=("PP-OCRv5_mobile_det", "prod/PP-OCRv5_mobile_det"), rec=("PP-OCRv5_mobile_rec", "prod/PP-OCRv5_mobile_rec")),
    "S1": dict(det=("PP-OCRv5_mobile_det", "prod/PP-OCRv5_mobile_det"), rec=("en_PP-OCRv5_mobile_rec", "en/en_PP-OCRv5_mobile_rec")),
    "S2": dict(det=None, rec=("PP-OCRv6_small_rec", "v6/PP-OCRv6_small_rec")),
    "S3": dict(det=("PP-OCRv6_small_det", "v6/PP-OCRv6_small_det"), rec=("PP-OCRv6_small_rec", "v6/PP-OCRv6_small_rec")),
}
ALLOWED = {"RA": ("S0", "S1", "S2"), "RB": ("S0", "S1", "S2"), "F": ("S0", "S1", "S3")}
MANIFEST_KEYS = {"prod_det": "prod/PP-OCRv5_mobile_det", "prod_rec": "prod/PP-OCRv5_mobile_rec", "en_rec": "en/en_PP-OCRv5_mobile_rec",
                 "PP-OCRv6_small_rec": "v6/PP-OCRv6_small_rec", "PP-OCRv6_small_det": "v6/PP-OCRv6_small_det"}


def sha(p) -> str:
    return hashlib.sha256(Path(p).read_bytes()).hexdigest()


def fail(msg: str):
    raise SystemExit("ABORT: " + msg)


def mount(key_dir: str) -> Path:
    root, rest = key_dir.split("/", 1)
    return PATHS[root] / rest


# ------------------------------------------------------------------------------------------------------ preflight (no OCR) --------
def verify_freeze(v2: Path) -> dict:
    f = json.loads((v2 / "FREEZE.json").read_text(encoding="utf-8"))
    for n, h in f["files"].items():
        if sha(v2 / n) != h:
            fail(f"protocol file changed after freezing: {n}")
    return json.loads((v2 / "MANIFEST.json").read_text(encoding="utf-8"))


def verify_harness(v2: Path, scripts: Path, require=True) -> bool:
    hf = v2 / "HARNESS_FREEZE.json"
    if not hf.exists():
        if require:
            fail("HARNESS_FREEZE.json missing")
        return False
    for n, h in json.loads(hf.read_text(encoding="utf-8"))["files"].items():
        if sha(scripts / n) != h:
            fail(f"harness file changed after freezing: {n}")
    return True


def verify_models(man: dict, paths=PATHS) -> int:
    n = 0
    for key, rel in MANIFEST_KEYS.items():
        for fname, h in man["models"][key].items():
            if fname == "commit":
                continue
            p = mount(rel) / fname
            if not p.exists() or sha(p) != h:
                fail(f"model file missing or different: {key}/{fname}")
            n += 1
    return n


def verify_scripts(man: dict) -> int:
    for rel, h in man["scripts_pinned"].items():
        p = PATHS["svc"] / rel.split("ai-service/app/", 1)[1] if rel.startswith("ai-service/app/") else PATHS["scripts"] / rel.rsplit("/", 1)[1]
        if sha(p) != h:
            fail(f"pinned script differs: {rel}")
    return len(man["scripts_pinned"])


def assert_absent(paths=FORBIDDEN):
    for p in paths:
        if Path(p).exists():
            fail(f"a forbidden path is visible inside the OCR container: {p}")


def assert_no_gt(gt: Path = PATHS["gt"]):
    if gt.exists():
        fail("ground truth is mounted in an OCR container (never allowed)")


def assert_clean_raw(raw: Path):
    if raw.exists() and any(raw.iterdir()):
        fail("raw output folder is not empty")


def verify_staging(stage: Path, expect_dev: int = 82) -> dict:
    """The staged folder must hold exactly the approved development images and the allowed frozen inputs, and every image must match its recorded hash."""
    smf = json.loads((stage / "staging_manifest.json").read_text(encoding="utf-8"))
    dev = smf["dev"]
    if len(dev) != expect_dev or len(set(dev)) != expect_dev or set(smf["images"]) != set(dev):
        fail("staging manifest does not list exactly the expected development images")
    if {p.name for p in stage.iterdir()} != ALLOWED_TOP:
        fail("staging folder holds unexpected entries")
    if {p.name for p in (stage / "300").iterdir()} != set(dev):
        fail("staged images are not exactly the approved development images")
    for n in dev:
        if sha(stage / "300" / n) != smf["images"][n]:
            fail("a staged development image differs from its recorded hash")
    return smf


def verify_inputs(stage: Path, man: dict, harness_inputs: dict):
    smf = verify_staging(stage)
    if sha(stage / "staging_manifest.json") != harness_inputs.get("staging_manifest.json"):
        fail("staging manifest differs from the harness freeze")
    d, dev = man["data"], smf["dev"]
    if not set(d["labelled_dev_images"]) <= set(dev) or any(smf["images"][n] != h for n, h in d["labelled_dev_images"].items()):
        fail("labelled images are not development images or differ from the frozen manifest")
    w = d["warmup_image"]
    if w["file"] not in dev or smf["images"][w["file"]] != w["sha256"] or w["file"] in d["labelled_dev_images"]:
        fail("warm-up image is wrong")
    if smf["split_sha256"] != d["split_file"]["sha256"] or smf["dataset_manifest_sha256"] != d["dataset_manifest"]["sha256"]:
        fail("staging manifest does not belong to the frozen split and dataset manifest")
    cm_hash = sha(stage / "crops_manifest.json")
    if not cm_hash == d["m38_crops_manifest"]["sha256"] == smf["crops_manifest_sha256"]:
        fail("crops manifest differs")
    crops = json.loads((stage / "crops_manifest.json").read_text())["crops"]
    if len(crops) != d["m38_crops_manifest"]["crops"] or {p.name for p in (stage / "crops").iterdir()} != set(crops):
        fail("staged crops are not exactly the frozen crops")
    for n, c in crops.items():
        if sha(stage / "crops" / n) != c["sha256"]:
            fail(f"staged crop hash differs: {n}")
    if sha(stage / "B_polygons.jsonl") != d["m38_b0_polygons"]["sha256"] or smf["polygons_sha256"] != d["m38_b0_polygons"]["sha256"]:
        fail("saved polygons differ")
    polys = [json.loads(l) for l in open(stage / "B_polygons.jsonl", encoding="utf-8")]
    regions = sum(len(p["polys"]) for p in polys)
    if [p["filename"] for p in polys] != dev or regions != d["m38_b0_polygons"]["regions"]:
        fail("saved polygons do not match the staged development images")
    return smf, dict(dev_images_hashed_individually=len(dev), crops_hashed=len(crops), polygons=regions, labelled=len(d["labelled_dev_images"]))


def preflight(require_harness=True):
    assert_absent(); assert_no_gt()
    man = verify_freeze(PATHS["v2"])
    harness = verify_harness(PATHS["v2"], PATHS["scripts"], require_harness)
    hin = json.loads((PATHS["v2"] / "HARNESS_FREEZE.json").read_text(encoding="utf-8")).get("inputs", {}) if harness else {}
    out = dict(protocol=man["protocol"], harness_verified=harness, model_files_hashed=verify_models(man), scripts_pinned=verify_scripts(man))
    smf, info = verify_inputs(PATHS["inp"], man, hin); out.update(info); out["dev"] = len(smf["dev"])
    return man, smf["dev"], list(man["data"]["labelled_dev_images"]), out


def scan_sensitive(roots):
    """Files that must not be reachable by the OCR runner: TIFF images outside the staged folder and any label, annotation, ground-truth or metadata file."""
    import re
    tifs, sensitive = [], []
    for root in roots:
        for dirpath, _dirs, files in os.walk(root):
            for f in files:
                low = f.lower(); full = os.path.join(dirpath, f)
                if low.endswith((".tif", ".tiff")):
                    tifs.append(full)
                if re.search(r"ground|dev40|annotation|data\.xlsx|label|truth", low):
                    sensitive.append(full)
    return tifs, sensitive


def audit_container():
    """Run INSIDE the runner container: the sealed dataset must not be reachable. Prints counts and mount points only."""
    import re
    assert_absent(); assert_no_gt()
    roots = [str(PATHS[k]) for k in ("inp", "prod", "en", "v6", "scripts", "svc", "raw", "out", "v2") if PATHS[k].exists()]
    tifs, sensitive = scan_sensitive(roots)
    staged = [t for t in tifs if t.replace("\\", "/").startswith("/input/300/")]
    folders = set(); mounts = []
    for line in open("/proc/self/mountinfo", encoding="utf-8", errors="replace"):
        for m in re.finditer(r"datasets/([^/\s]+)", line):
            folders.add(m.group(1))
        parts = line.split()
        if len(parts) > 4 and parts[4].startswith(("/input", "/w/", "/poc", "/svc", "/raw", "/out", "/v2", "/data", "/gt", "/split", "/m38", "/stage", "/ann")):
            mounts.append(parts[4])
    allowed = {"idrbt-dualocr-input", "idrbt-dualocr", "trocr-poc-models", "ppocrv6-models"}
    res = dict(forbidden_paths_absent=True, tiff_files_reachable=len(tifs), tiff_files_in_staged_input=len(staged), tiff_files_elsewhere=len(tifs) - len(staged),
               label_or_metadata_like_files_reachable=len(sensitive), dataset_folders_in_mounts=sorted(folders), unexpected_dataset_folders=sorted(folders - allowed), container_mount_points=sorted(set(mounts)))
    print(json.dumps(res, indent=1))
    if len(tifs) != len(staged) or sensitive or folders - allowed:
        fail("the OCR container can reach files it must not reach")
    return res


# ------------------------------------------------------------------------------------------------------ generic run loop --------
def stats(v):
    s = sorted(v); n = len(s)
    return dict(n=n, mean=round(sum(s) / n, 4), median=round(s[n // 2], 4), p95=round(s[min(n - 1, int(round(.95 * (n - 1))))], 4), max=round(s[-1], 4)) if n else dict(n=0)


def cgroup_peak_mb():
    for p in ("/sys/fs/cgroup/memory.peak", "/sys/fs/cgroup/memory/memory.max_usage_in_bytes"):
        try:
            return round(int(Path(p).read_text().strip()) / 1048576)
        except (OSError, ValueError):
            pass
    return None


def run_items(items, fn, rawp: Path, record):
    """items: [(id, payload)]. fn(payload) -> record fields. Write-once jsonl; every failure is recorded, never silently retried."""
    times, cpu, errs = [], [], {}
    with open(rawp, "x", encoding="utf-8") as fh:
        for ident, payload in items:
            t, c = time.perf_counter(), time.process_time()
            try:
                body, err = fn(payload), None
            except Exception as e:  # noqa: BLE001 - class name only: messages could echo content
                body, err = None, f"INFERENCE_ERROR:{type(e).__name__}"; errs[ident] = err
            times.append(time.perf_counter() - t); cpu.append(time.process_time() - c)
            fh.write(json.dumps(record(ident, body, err, times[-1])) + "\n"); fh.flush()
    return times, cpu, errs


def finish(out: Path, tag: str, times, cpu, load_s, errs, extra=None):
    meta = dict(protocol="DUALOCR-2", run=tag, failures=errs, load_s=round(load_s, 2), wall_s=stats(times), cpu_s=stats(cpu),
                peak_rss_mb=round(resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024), cgroup_peak_mb=cgroup_peak_mb(), **(extra or {}))
    (out / f"run_{tag}.json").write_text(json.dumps(meta, indent=1)); return meta


# ------------------------------------------------------------------------------------------------------ models --------
def make_rec(S: str):
    from paddleocr import TextRecognition
    name, rel = SYS[S]["rec"]
    return TextRecognition(model_name=name, model_dir=str(mount(rel)), device="cpu", enable_mkldnn=False, cpu_threads=THREADS)


def make_pipe(S: str):
    from paddleocr import PaddleOCR
    (dn, dr), (rn, rr) = SYS[S]["det"], SYS[S]["rec"]
    return PaddleOCR(text_detection_model_name=dn, text_recognition_model_name=rn, text_detection_model_dir=str(mount(dr)), text_recognition_model_dir=str(mount(rr)),
                     use_doc_orientation_classify=False, use_doc_unwarping=False, use_textline_orientation=False, device="cpu", enable_mkldnn=False, cpu_threads=THREADS)


def recognise_polygons(img, polys, rec, crop_polygon, np):
    """The M3.8 shared-detection path: crop every saved polygon, recognise crops ordered by aspect ratio (as hybrid_ocr), map back to reading order."""
    crops, kept = [], []
    for p in polys:
        try:
            c = crop_polygon(img, np.asarray(p, dtype=np.float32))
        except Exception:  # noqa: BLE001 - an unusable polygon is skipped, as in M3.8
            c = None
        if c is not None:
            crops.append(c); kept.append(p)
    lines = []
    if crops:
        order = sorted(range(len(crops)), key=lambda i: crops[i].shape[1] / crops[i].shape[0]); res = {}
        for idx, r in zip(order, rec.predict([crops[i] for i in order])):
            res[idx] = (str(r["rec_text"]), float(r["rec_score"]))
        lines = [dict(text=res[i][0], conf=res[i][1], poly=kept[i]) for i in range(len(kept))]
    return lines


# ------------------------------------------------------------------------------------------------------ real runs (NOT executed in this stage) --------
def run_experiment(kind: str, S: str):
    if S not in ALLOWED[kind]:
        fail(f"{S} is not part of experiment {kind}")
    man, dev, labelled, info = preflight(); raw = PATHS["raw"]; devset = set(dev)
    rawp = raw / f"{kind}_{S}.jsonl"
    if rawp.exists():
        fail("raw output exists: refusing to overwrite")
    import cv2, numpy as np
    sys.path.insert(0, str(PATHS["scripts"]))

    def path_of(n):
        if n not in devset:
            fail("non-development file requested")
        return str(PATHS["inp"] / "300" / n)

    t0 = time.perf_counter()
    if kind == "RA":
        rec = make_rec(S); load_s = time.perf_counter() - t0
        mf = json.loads((PATHS["inp"] / "crops_manifest.json").read_text())["crops"]
        next(iter(rec.predict(cv2.imread(str(PATHS["inp"] / "crops" / WARMUP_CROP)))))        # warm-up on a dev crop outside the 40 (discarded)
        items = [(n, str(PATHS["inp"] / "crops" / n)) for n in sorted(mf)]
        def fn(p):
            r = next(iter(rec.predict(cv2.imread(p)))); return dict(text=str(r["rec_text"]), conf=float(r["rec_score"]))
        times, cpu, errs = run_items(items, fn, rawp, lambda i, b, e, t: dict(id=i, text=(b or {}).get("text", ""), conf=(b or {}).get("conf", 0.0), error=e, time_s=round(t, 4)))
        return finish(PATHS["out"], f"RA_{S}", times, cpu, load_s, errs, dict(items=len(items)))
    if kind == "RB":
        from hybrid_ocr import load_image, crop_polygon
        rec = make_rec(S); load_s = time.perf_counter() - t0
        polys = {r["filename"]: r for r in map(json.loads, open(PATHS["inp"] / "B_polygons.jsonl", encoding="utf-8"))}
        w = polys[WARMUP_IMAGE]; recognise_polygons(load_image(path_of(WARMUP_IMAGE)), w["polys"][:3], rec, crop_polygon, np)   # warm-up (discarded)
        def fn(n):
            pr = polys[n]; lines = recognise_polygons(load_image(path_of(n)), pr["polys"], rec, crop_polygon, np)
            return dict(width=pr["width"], height=pr["height"], lines=lines)
        times, cpu, errs = run_items([(n, n) for n in dev], fn, rawp,
                                     lambda i, b, e, t: dict(filename=i, error=e, width=(b or {}).get("width"), height=(b or {}).get("height"), time_s=round(t, 3), lines=(b or {}).get("lines", [])))
        return finish(PATHS["out"], f"RB_{S}", times, cpu, load_s, errs, dict(items=len(dev)))
    ocr = make_pipe(S); load_s = time.perf_counter() - t0                                   # kind == "F"
    from PIL import Image

    class TO(Exception):
        pass

    def one(path):
        with Image.open(path) as im:
            w, h = im.size
        signal.signal(signal.SIGALRM, lambda *_: (_ for _ in ()).throw(TO())); signal.alarm(TIMEOUT_S)
        try:
            r = ocr.predict(path)[0]
            return dict(width=w, height=h, lines=[dict(text=str(t), conf=float(s), poly=[[float(a), float(b)] for a, b in p]) for t, s, p in zip(r["rec_texts"], r["rec_scores"], r["rec_polys"])])
        finally:
            signal.alarm(0)
    one(path_of(WARMUP_IMAGE))                                                                # warm-up on a dev image outside the 40 (discarded)
    times, cpu, errs = run_items([(n, path_of(n)) for n in dev], one, rawp,
                                 lambda i, b, e, t: dict(filename=i, error=e, width=(b or {}).get("width"), height=(b or {}).get("height"), time_s=round(t, 3), lines=(b or {}).get("lines", [])))
    return finish(PATHS["out"], f"F_{S}", times, cpu, load_s, errs, dict(items=len(dev)))


# ------------------------------------------------------------------------------------------------------ dry run (no OCR) and self-test --------
def dry(load_models: bool):
    man, dev, labelled, info = preflight()
    raw = PATHS["raw"]; assert_clean_raw(raw)
    plan = dict(RA=dict(systems=ALLOWED["RA"], inputs=info["crops_hashed"]), RB=dict(systems=ALLOWED["RB"], inputs=len(dev), regions=info["polygons"]), F=dict(systems=ALLOWED["F"], inputs=len(dev)))
    info["plan"] = plan; info["raw_folder_empty"] = True; info["ground_truth_mounted"] = False; info["forbidden_paths_absent"] = True
    if load_models:   # constructors only: NO inference, no image is read
        loads = {}
        for kind, S in (("rec", "S0"), ("rec", "S1"), ("rec", "S2"), ("pipe", "S0"), ("pipe", "S1"), ("pipe", "S3")):
            t = time.perf_counter(); obj = make_rec(S) if kind == "rec" else make_pipe(S)
            loads[f"{kind}_{S}"] = dict(load_s=round(time.perf_counter() - t, 2), peak_rss_mb=round(resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1024)); del obj
        info["model_construction_only"] = loads; info["cgroup_peak_mb"] = cgroup_peak_mb()
    print(json.dumps(info, indent=1)); return info


def selftest():
    """Label-free plumbing test: generic numeric arrays and a stub recogniser; no cheque image, no label, no model inference."""
    import tempfile
    import numpy as np
    sys.path.insert(0, str(PATHS["scripts"]))
    from hybrid_ocr import crop_polygon
    ok = []
    def check(name, cond):
        ok.append(bool(cond)); print(("PASS " if cond else "FAIL ") + name)
    tmp = Path(tempfile.mkdtemp())
    # write-once and record format
    rawp = tmp / "x.jsonl"
    items = [("a", 1), ("b", 2), ("c", 3)]
    def fn(p):
        if p == 2:
            raise ValueError("boom with content that must not leak")
        return dict(text=f"t{p}")
    times, cpu, errs = run_items(items, fn, rawp, lambda i, b, e, t: dict(id=i, text=(b or {}).get("text", ""), error=e, time_s=round(t, 4)))
    rows = [json.loads(l) for l in open(rawp)]
    check("run loop writes one record per item", len(rows) == 3 and [r["id"] for r in rows] == ["a", "b", "c"])
    check("a failure is recorded by class name only, never retried", errs == {"b": "INFERENCE_ERROR:ValueError"} and rows[1]["error"] == "INFERENCE_ERROR:ValueError" and "boom" not in json.dumps(rows))
    check("timing and cpu lists align with the items", len(times) == 3 and len(cpu) == 3)
    try:
        run_items(items, fn, rawp, lambda *a: {}); check("write-once: an existing raw file is refused", False)
    except FileExistsError:
        check("write-once: an existing raw file is refused", True)
    meta = finish(tmp, "T", times, cpu, 0.1, errs, dict(items=3))
    check("run summary carries wall, cpu, peak rss and failures", meta["wall_s"]["n"] == 3 and meta["peak_rss_mb"] > 0 and meta["failures"] == errs and (tmp / "run_T.json").exists())
    # shared-detection path on a generic numeric array with a stub recogniser
    class Stub:
        def predict(self, crops):
            return [dict(rec_text=f"w{c.shape[1]}", rec_score=0.5) for c in crops]
    img = np.full((200, 600, 3), 200, np.uint8)
    polys = [[[10, 10], [200, 10], [200, 40], [10, 40]], [[250, 60], [580, 60], [580, 90], [250, 90]], [[5, 5], [5, 5], [5, 5], [5, 5]]]
    lines = recognise_polygons(img, polys, Stub(), crop_polygon, np)
    check("shared-detection path keeps reading order and skips an unusable polygon", len(lines) == 2 and lines[0]["text"] != lines[1]["text"] and lines[0]["poly"] == polys[0])
    # guards (the name-based sealed-image guard is replaced by physical absence: see the staging and reachability checks below)
    gt = tmp / "gt"; gt.mkdir()
    try:
        assert_no_gt(gt); check("ground-truth guard refuses a mounted /gt", False)
    except SystemExit:
        check("ground-truth guard refuses a mounted /gt", True)
    check("ground-truth guard accepts its absence", (assert_no_gt(tmp / "absent") or True))
    try:
        run_experiment("RA", "S3"); check("a system outside the experiment is refused", False)
    except SystemExit:
        check("a system outside the experiment is refused", True)
    # hardened inputs: staging verification, forbidden paths and the reachability scan, on generic temporary files (no cheque image)
    import shutil
    st = tmp / "stage"; (st / "300").mkdir(parents=True); (st / "crops").mkdir()
    names = ["Cheque 000001.tif", "Cheque 000002.tif", "Cheque 000003.tif"]
    for n in names:
        (st / "300" / n).write_bytes(n.encode() * 3)
    for n in ("crops_manifest.json", "B_polygons.jsonl"):
        (st / n).write_text("{}")
    def manifest(extra=None):
        d = dict(dev=names, images={n: sha(st / "300" / n) for n in names}); d.update(extra or {})
        (st / "staging_manifest.json").write_text(json.dumps(d))
    manifest()
    check("staging verification accepts exactly the listed development images", len(verify_staging(st, expect_dev=3)["dev"]) == 3)
    (st / "300" / "Cheque 000009.tif").write_bytes(b"stray")
    try:
        verify_staging(st, expect_dev=3); check("an extra image in the staged folder is refused", False)
    except SystemExit:
        check("an extra image in the staged folder is refused", True)
    (st / "300" / "Cheque 000009.tif").unlink()
    (st / "notes.txt").write_text("x")
    try:
        verify_staging(st, expect_dev=3); check("an extra top-level entry in the staged folder is refused", False)
    except SystemExit:
        check("an extra top-level entry in the staged folder is refused", True)
    (st / "notes.txt").unlink()
    (st / "300" / names[0]).write_bytes(b"changed")
    try:
        verify_staging(st, expect_dev=3); check("a staged image that differs from its hash is refused", False)
    except SystemExit:
        check("a staged image that differs from its hash is refused", True)
    (st / "300" / names[0]).write_bytes(names[0].encode() * 3)
    (st / "300" / names[1]).unlink()
    try:
        verify_staging(st, expect_dev=3); check("a missing staged image is refused", False)
    except SystemExit:
        check("a missing staged image is refused", True)
    try:
        assert_absent((str(tmp),)); check("a visible forbidden path is refused", False)
    except SystemExit:
        check("a visible forbidden path is refused", True)
    check("absent forbidden paths are accepted", assert_absent((str(tmp / "nowhere"),)) is None)
    probe = tmp / "probe"; probe.mkdir(); (probe / "other.TIF").write_bytes(b"x"); (probe / "dev40_labels.csv").write_text("x"); (probe / "cheque_annotations.csv").write_text("x")
    t_, s_ = scan_sensitive([str(probe)])
    check("the reachability scan finds a stray TIFF and label or annotation files", len(t_) == 1 and len(s_) == 2)
    check("the runner has no mount path for the original dataset, split, annotations or M3.8 outputs", not any(k in PATHS for k in ("data", "split", "m38", "m38res")))
    src = Path(__file__).read_text(encoding="utf-8")
    check("the runner source never names a label file", ("dev40_" + "ground_truth") not in src and ("import " + "csv") not in src)
    print("SELFTEST", "PASS" if all(ok) else "FAIL", f"({sum(ok)}/{len(ok)})")
    return all(ok)


if __name__ == "__main__":
    mode = sys.argv[1] if len(sys.argv) > 1 else ""
    if mode == "selftest":
        sys.exit(0 if selftest() else 1)
    if mode == "dry":
        dry("--load-models" in sys.argv); sys.exit(0)
    if mode == "mounts":
        audit_container(); sys.exit(0)
    if mode in ALLOWED and len(sys.argv) > 2:
        print("DONE", json.dumps(run_experiment(mode, sys.argv[2]))); sys.exit(0)
    sys.exit("usage: dualocr_run.py selftest | dry [--load-models] | mounts | RA|RB|F <system>")
