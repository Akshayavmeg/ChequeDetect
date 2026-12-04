import sys; sys.path.insert(0, str(__import__("pathlib").Path(__file__).resolve().parents[1]))
import b1_dataset_audit as b

def test_groups_split_on_bank_and_gap():
    bank = {"Cheque 000001.tif": "A", "Cheque 000002.tif": "A", "Cheque 000009.tif": "A", "Cheque 000010.tif": "B"}
    g = b.groups(list(bank), bank)
    assert g["Cheque 000001.tif"] == g["Cheque 000002.tif"] != g["Cheque 000009.tif"] != g["Cheque 000010.tif"]

def test_invalid_and_overlap_detected():
    dsm = {"Cheque 000001.tif": dict(width=100, height=50, dpi=[300, 300], mode="RGB", sha256="x")}
    rows = {"Cheque 000001.tif": dict(w=100.0, h=50.0, boxes=dict(date=[10, 10, 40, 30], payee=[30, 10, 60, 30], ifsc=[5, 5, 200, 20]))}
    r = b.audit(["Cheque 000001.tif"], dsm, rows, {"Cheque 000001.tif": "A"}, dict(proposals={}, proposal_classes=set()))
    assert r["classes"]["ifsc"]["invalid_count"] == 1 and "date|payee" in r["overlapping_pairs"]
    assert r["classes"]["bank_name"]["status"] == "NO_BOXES" and "bank_name" in r["classes_not_trainable_until_human_annotation"]
    assert "signature" not in str(r["classes"])
