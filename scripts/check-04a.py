"""Validate the research inventory. No network, activation, or secret resolution.

Python 3.10+ standard library. --export writes the joined field catalogue to stdout.
"""
import argparse
import csv
from datetime import date
from pathlib import Path
import re
import sys
from urllib.parse import urlsplit

ROOT = Path(__file__).resolve().parents[1]
DOC = ROOT / "docs/data-providers"
BASE = ("id authority dataset fields basis unit currency cadence clock history revisions delay "
        "alternative transform source").split()
GROUPS = {"routes": ("B", 14), "markets": ("M", 72), "economics": ("E", 89),
          "company": ("C", 24), "news": ("N", 15)}
SCHEMA = {k: BASE + ("sector priority horizon".split() if k == "markets" else []) for k in GROUPS}
SCHEMA.update(
    authorities="authority family account access reviewed active training target".split(),
    lanes="lane datasets owner qualification implementation phase age type purpose output verification".split(),
    reactions="group scenarios datasets anchor controls history".split(),
)
FAMILIES = {"Upstox": "UPSTOX", "RBI": "RBI", "MoSPI": "MOSPI", "NSE": "NSE", "NSDL": "NSDL",
            "SEBI": "SEBI", "PIB": "PIB", "Federal Reserve Bank of St. Louis": "FRED"}
UPSTREAM = {"Kite Connect via S1": "S1", "MBDC": "S1", "NSE via S1": "S1",
            "QFAE": "S2", "Sentinel": "Sentinel"}
# Only named, already-implemented slices have invented-input evidence.
FIXTURES = set("B002 B003 B005 B007 B008 B010 B011 B012 B013 M031".split())
BLOCKED = set("E041 E076 E079 E083".split())


def require(ok, message):
    if not ok:
        raise ValueError(message)


def read(name):
    with (DOC / f"04a-{name}.csv").open(encoding="utf-8-sig", newline="") as file:
        rows = csv.DictReader(file, strict=True)
        require(rows.fieldnames == SCHEMA[name], f"{name} header")
        return list(rows)


def index(rows, key):
    result = {}
    for row in rows:
        value = row[key]
        require(value not in result, f"duplicate {key} {value}")
        result[value] = row
    return result


def expand(spec):
    for term in spec.split():
        match = re.fullmatch(r"([BCEMN])(\d{3})(?:-\1(\d{3}))?", term)
        require(match, f"bad reference {term}")
        prefix, start, end = match.groups()
        require(not end or start < end, term)
        for n in range(int(start), int(end or start) + 1):
            yield f"{prefix}{n:03}"


def evidence_links():
    studies = [*DOC.glob("04a-*.md"), ROOT / "docs/financial-research/04a-company-reactions.md",
               ROOT / "docs/status/gmie-04a.md"]
    return {link for p in studies
            for link in re.findall(r"\]\((https://[^ )\n]+)\)", p.read_text(encoding="utf-8"))}


def check(data, citations):
    for name, cols in SCHEMA.items():
        for n, row in enumerate(data[name], 2):
            require(list(row) == cols and all(v and v == v.strip() and v[0] not in "=+@-"
                    and v.isprintable() for v in row.values()), f"{name} invalid cell at {n}")
    providers = index(data["authorities"], "authority")
    for name, p in providers.items():
        family = "UPSTREAM" if name in UPSTREAM else FAMILIES.get(name, "OUTSIDE")
        require(p["family"] == family and p["active"] == "OFF" and p["training"] == "DENY"
                and p["target"] == "NIFTY_50_ONLY", f"{name} invalid authority or grant")
        require(p["account"] in set("ABCDEFG") and p["access"] in
                {"CLARIFY", "INTERNAL", "BLOCKED", "CONTRACT"}, f"{name} account")
        require(date.fromisoformat(p["reviewed"]) == date(2027, 1, 2), f"{name} evidence date")
    lanes = index(data["lanes"], "lane")
    require(set(lanes) == {f"L{n:02}" for n in range(1, 32)}, "lane inventory")
    links = {}
    for key, lane in lanes.items():
        require(re.fullmatch(r"L\d\d", key) and re.fullmatch(r"04[BC]|0[6-9]|1[0-5]", lane["phase"]), key)
        require(lane["age"] in "DEFINITION QUOTE BAR NEWS RELEASE FILING EDGE EXPECTATION REPORT".split(), key)
        require(lane["implementation"] in "NONE PARTIAL UPSTREAM FIXTURE WIRED_OFF".split(), key)
        require(lane["qualification"] in "DOCUMENTED UNVERIFIED RESEARCH_ONLY LICENSING_BLOCKED SYNTHETICALLY_VERIFIED".split(), key)
        for item in expand(lane["datasets"]):
            require(item not in links, f"{item} multiple lanes")
            links[item] = lane
    fields = index([row for name in GROUPS for row in data[name]], "id")
    for group, (prefix, size) in GROUPS.items():
        expected = {f"{prefix}{i:03}" for i in range(1, size + 1)}
        require(expected == {row["id"] for row in data[group]}, f"incomplete {group} inventory")
    require(fields.keys() == links.keys(), "unassigned field or unknown lane member")
    require(providers.keys() == {row["authority"] for row in fields.values()}, "authority mismatch")
    for code, row in fields.items():
        path = urlsplit(row["source"])
        require(row["source"] in citations, f"{code} missing evidence index entry")
        require(path.scheme == "https" and path.hostname and not path.username
                and not re.search(r"(?i)(token|api_?key|password)=", row["source"]), f"{code} reference")
        require(row["basis"] in {"DIRECT", "DERIVED", "PROXY", "UNAVAILABLE"}, code)
        if code.startswith("M"):
            require(row["priority"] in {"1", "2", "3"}, f"{code} priority")
        for ref in re.findall(r"\b[BCEMN]\d{3}\b", row["alternative"] + " " + row["transform"]):
            require(ref in fields, f"{code} unknown dependency {ref}")
        lane = links[code]
        require(lane["implementation"] != "FIXTURE" or code in FIXTURES, f"{code} unsupported fixture")
        require((lane["implementation"] == "UPSTREAM") == (row["authority"] in UPSTREAM),
                f"{code} upstream boundary")
        state = lane["qualification"]
        require(lane["owner"] == UPSTREAM.get(row["authority"], "S4"), f"{code} owner")
        require((code in FIXTURES) == (state == "SYNTHETICALLY_VERIFIED"), f"{code} fixture proof")
        require((code in BLOCKED) == (state == "LICENSING_BLOCKED"), f"{code} prohibition")
        require((code == "B002") == (lane["implementation"] == "WIRED_OFF"), f"{code} wiring")
        require(row["basis"] != "UNAVAILABLE" or state in {"RESEARCH_ONLY", "UNVERIFIED"}, code)

    historical = (ROOT / "docs/testing/gmie-01.md").read_text(encoding="utf-8")
    legacy = re.findall(r"^\|(M\d\d)\|", historical, re.M)
    require(len(legacy) == 76 and len(set(legacy)) == 76, "historical scenarios changed")
    cases = []
    for key, item in index(data["reactions"], "group").items():
        require(re.fullmatch(r"RG\d\d", key) and set(expand(item["datasets"])) <= fields.keys(), key)
        cases.extend(item["scenarios"].split())
    require(sorted(cases) == sorted(legacy + [f"M{i}" for i in range(77, 85)]), "scenario gap or duplicate")
    return [{**row, **providers[row["authority"]], **links[key]} for key, row in fields.items()]


def check_global_review(tables, review):
    """The implementation crosswalk supplements the historical inventory without changing its grants."""
    ids = re.findall(r"^\| (M\d{3}) \|", review, re.MULTILINE)
    require(sorted(ids) == sorted(row["id"] for row in tables["markets"]), "incomplete or duplicate global review")
    routes = re.findall(r"^\| (B\d{3}) \|", review, re.MULTILINE)
    expected = {"B001", "B002", "B003", "B004", "B014"}
    require(sorted(routes) == sorted(expected), "global implementation scope")
    for row in tables["routes"]:
        if row["id"] in expected:
            require(row["authority"] == "Upstox", "global route authority")
            if row["basis"] == "DIRECT":
                require(row["source"] in review, f"missing product citation {row['id']}")


def negative_checks(data, citations):
    probes = [("routes", "id", "B002"), ("routes", "authority", "missing"),
              ("routes", "alternative", "C999"), ("company", "source", ""),
              ("authorities", "active", "ON"), ("authorities", "training", "GRANTED"),
              ("authorities", "target", "BANKNIFTY"), ("authorities", "family", "UPSTOX"),
              ("lanes", "datasets", "B999"), ("lanes", "qualification", "AUTHENTICATED_VERIFIED"),
              ("lanes", "implementation", "WIRED_OFF"), ("lanes", "implementation", "FIXTURE"),
              ("routes", "source", "https://example.invalid/missing"),
              ("routes", "basis", "LIVE"), ("reactions", "scenarios", "M01")]
    for name, column, value in probes:
        changed = [{**data[name][0], column: value}, *data[name][1:]]
        try:
            check({**data, name: changed}, citations)
        except ValueError:
            continue
        raise ValueError(f"missed invalid {name}.{column}")
    return len(probes)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--export", action="store_true")
    args = parser.parse_args()
    tables = {name: read(name) for name in SCHEMA}
    links = evidence_links()
    joined = check(tables, links)
    check_global_review(tables, (DOC / "04b1-upstox.md").read_text(encoding="utf-8"))
    rejected = negative_checks(tables, links)
    if args.export:
        sys.stdout.reconfigure(encoding="utf-8", newline="")
        columns = list(dict.fromkeys(k for row in joined for k in row if k != "datasets"))
        writer = csv.DictWriter(sys.stdout, columns, extrasaction="ignore", lineterminator="\n")
        writer.writeheader()
        writer.writerows(joined)
    else:
        print(f"{len(joined)} field groups, {len(tables['authorities'])} authority labels, "
              f"{len(tables['lanes'])} lanes, 76 + 8 scenarios, {rejected} negative probes passed")
