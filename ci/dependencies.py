"""Check the public component commits in the build SBOM against OSV."""
import json
import re
import urllib.request
from pathlib import Path

pins = set()
for workflow in Path(".github/workflows").glob("*"):
    for line in workflow.read_text().splitlines():
        if "uses:" in line:
            match = re.fullmatch(r"\s*- uses: ([\w./-]+)@([a-f0-9]{40})", line)
            if not match:
                raise SystemExit("Unpinned action")
            pins.add(match.groups())

bom = json.loads(Path("build/bom.cdx.json").read_text())
actions = {(entry["name"], entry["version"]) for entry in bom["components"]
           if entry.get("purl", "").startswith("pkg:github/")}
if not actions or actions != pins or bom["dependencies"] != [{"ref": "apk", "dependsOn": []}]:
    raise SystemExit("SBOM and build inputs disagree")
queries = [{"commit": c} for c in sorted({commit for _, commit in actions})]
req = urllib.request.Request("https://api.osv.dev/v1/querybatch",
        json.dumps({"queries": queries}).encode(), {"Content-Type": "application/json"})
with urllib.request.urlopen(req, timeout=45) as response:
    results = json.load(response)["results"]
coverage = {"commit_queries": queries, "results": results,
            "unsupported": [c["name"] for c in bom["components"]
                            if (c["name"], c["version"]) not in actions]}
print(coverage)
Path("build/osv.json").write_text(json.dumps(coverage, indent=2))
if len(results) != len(queries) or any(not isinstance(r, dict) or r.get("vulns")
                                       or r.get("next_page_token") or r.get("error") for r in results):
    raise SystemExit("Review action dependencies")
