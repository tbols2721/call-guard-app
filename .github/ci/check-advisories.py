"""Check exact resolved Maven coordinates. No source, secrets or project names are sent."""
import json
import re
import subprocess
import sys
from pathlib import Path

COORD = re.compile(r"[A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+@[A-Za-z0-9_.+-]+")
ID = re.compile(r"GHSA-[A-Za-z0-9-]+")


def query(coords, kind):
    p = subprocess.run([
        "gh", "api", "--method", "GET", "--paginate", "/advisories",
        "-f", "ecosystem=maven", "-f", "type=" + kind, "-F", "per_page=100",
        "-f", "affects=" + ",".join(coords),
    ], check=True, capture_output=True, text=True, timeout=75)
    # gh emits each REST page as a JSON array. Do not require the newer --slurp flag.
    rest = p.stdout.lstrip()
    pages = []
    while rest:
        page, offset = json.JSONDecoder().raw_decode(rest)
        pages.append(page)
        rest = rest[offset:].lstrip()
    return pages


def evaluate(coords, fetch=query):
    if not isinstance(coords, list) or not coords or not all(
        isinstance(c, str) and len(c) <= 250 and COORD.fullmatch(c) for c in coords
    ):
        raise ValueError("Expected a nonempty inventory of exact Maven coordinates")
    hits = set()
    for start in range(0, len(coords), 10):
        for kind in ("reviewed", "malware"):
            pages = fetch(coords[start:start + 10], kind)
            if not isinstance(pages, list) or not pages or any(not isinstance(p, list) for p in pages):
                raise ValueError("Unexpected paginated advisory response")
            for page in pages:
                for advisory in page:
                    ident = advisory["ghsa_id"]
                    severity = advisory["severity"]
                    if not isinstance(ident, str) or not ID.fullmatch(ident) or severity not in {
                        "unknown", "low", "medium", "moderate", "high", "critical",
                    }:
                        raise ValueError("Unexpected advisory fields")
                    if advisory["withdrawn_at"] is None and (kind == "malware" or severity in {"high", "critical"}):
                        hits.add(ident)
    return sorted(hits)


if __name__ == "__main__":
    try:
        inventory = json.loads(Path(sys.argv[1]).read_text())
        result = evaluate(inventory)
    except (ValueError, OSError, KeyError, TypeError, subprocess.SubprocessError) as err:
        raise SystemExit("Dependency check incomplete: " + type(err).__name__)
    for ident in result:
        print("Blocking advisory: https://github.com/advisories/" + ident)
    print(f"Checked {len(inventory)} resolved coordinates; {len(result)} blocking advisories")
    raise SystemExit(bool(result))
