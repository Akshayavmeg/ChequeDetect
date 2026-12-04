"""Reference-signature retrieval by EXACT CHEQUE NUMBER from the supplied signature dataset.

Dataset structure (discovered): validation-dataset/signature-dataset-112/ holds signatures/signature_NNN.png and a workbook with Account Number, Signature Image and Cheque Number.
Each crop was cut from one source cheque, so the reference is the signature of THE SAME cheque: a record-level comparison, NOT an independent authorised specimen. Cheque
numbers come from the original attributes workbook (matched through the source filename). Lookup is exact after removing spaces and hyphens; leading zeros are kept; there is
no fuzzy or prefix matching. 0 hits -> NOT_FOUND, 1 hit -> FOUND, more than one -> AMBIGUOUS (no reference is ever picked arbitrarily). The account number is NOT a lookup key.
Images are returned only through the authenticated API, never as static files.
"""
import json
import re
from pathlib import Path


def normalise_number(value: str | None) -> str | None:
    """Spaces and hyphens removed; digits (and leading zeros) untouched. None when nothing is left."""
    if value is None:
        return None
    v = re.sub(r"[\s-]", "", value)
    return v or None


normalise_account = normalise_number  # same rule; kept for the account number shown beside the cheque number


class ReferenceLibrary:
    def __init__(self, dataset_dir: Path, index_file: Path) -> None:
        self.dir = dataset_dir / "signatures"
        data = json.loads(index_file.read_text(encoding="utf-8"))
        self.cheques: dict[str, list[str]] = data["chequeNumbers"]
        self.records: dict[str, dict] = data["records"]
        self.split: dict[str, str] = {k: v["split"] for k, v in self.records.items()}

    def lookup(self, cheque_number: str | None) -> tuple[str, list[str]]:
        """-> (status, png names). NOT_AVAILABLE: no usable cheque number; NOT_FOUND: no exact match; AMBIGUOUS: several records; FOUND: exactly one."""
        num = normalise_number(cheque_number)
        if num is None:
            return "NOT_AVAILABLE", []
        names = [n for n in self.cheques.get(num, []) if (self.dir / n).is_file()]
        return ("NOT_FOUND", []) if not names else ("FOUND", names) if len(names) == 1 else ("AMBIGUOUS", names)

    def path(self, name: str) -> Path:
        return self.dir / name
