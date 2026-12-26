"""Validate extraction output files without connecting to either database."""
from __future__ import annotations

import argparse
import json
import re
from pathlib import Path

EXPECTED = re.compile(r"^\s*EXPECT\s+([A-Za-z0-9_.-]+\.lst)\s*$", re.MULTILINE)
ERROR = re.compile(r"^\s*((?:ORA|TBR|SP2|TBS|OSD|LRM)-\d{3,})", re.MULTILINE)
BEGIN = re.compile(r"^\s*BEGIN_METADATA\s+(\S+)\s*$", re.MULTILINE)
END = re.compile(r"^\s*END_METADATA\s+(\S+)\s*$", re.MULTILINE)


def inspect(directory: Path, encoding: str = "utf-8") -> dict:
    manifests = sorted(directory.glob("*manifest.lst"))
    expected: set[str] = set()
    skipped: list[str] = []
    issues: list[dict] = []
    for path in manifests:
        text = path.read_text(encoding=encoding, errors="replace")
        expected.update(EXPECTED.findall(text))
        skipped.extend(line.strip() for line in text.splitlines() if line.strip().startswith("SKIP_SENSITIVE_VIEW "))
        if ERROR.search(text):
            issues.append({"file": path.name, "reason": "manifest_error", "codes": sorted(set(ERROR.findall(text)))})
    if not manifests or not expected:
        issues.append({"reason": "no_expected_reports", "detail": "No extraction manifest or expected output entries found."})
    for filename in sorted(expected):
        path = directory / filename
        if not path.is_file():
            issues.append({"file": filename, "reason": "missing"})
            continue
        text = path.read_text(encoding=encoding, errors="replace")
        begin, end = BEGIN.findall(text), END.findall(text)
        if not begin or begin != end:
            issues.append({"file": filename, "reason": "missing_or_mismatched_markers"})
        codes = sorted(set(ERROR.findall(text)))
        if codes:
            issues.append({"file": filename, "reason": "query_error", "codes": codes})
    return {"directory": str(directory.resolve()), "status": "REVIEW_REQUIRED" if issues or skipped else "OUTPUT_FILES_CHECKED",
            "manifest_count": len(manifests), "expected_reports": len(expected), "issues": issues,
            "excluded_sensitive_views": skipped,
            "note": "Checks file presence, markers and visible client errors only; does not certify metadata completeness, row counts or untruncated values."}


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    parser.add_argument("--encoding", default="utf-8")
    args = parser.parse_args()
    if not args.directory.is_dir():
        parser.error("Output directory does not exist")
    result = inspect(args.directory, args.encoding)
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return 1 if result["status"] == "REVIEW_REQUIRED" else 0


if __name__ == "__main__":
    raise SystemExit(main())
