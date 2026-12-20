"""Check exact GitHub Actions commits with OSV. Send public hashes only."""
from pathlib import Path
import json
import re
import urllib.request

queries = []
for workflow in Path(".github/workflows").glob("*"):
    for line in workflow.read_text().splitlines():
        if "uses:" in line:
            match = re.fullmatch(r"\s*- uses: [\w./-]+@([a-f0-9]{40})", line)
            if not match:
                raise SystemExit("Unpinned action")
            query = {"commit": match[1]}
            if query not in queries:
                queries.append(query)
if not queries:
    raise SystemExit("No action pins found")
req = urllib.request.Request("https://api.osv.dev/v1/querybatch",
        json.dumps({"queries": queries}).encode(), {"Content-Type": "application/json"})
with urllib.request.urlopen(req, timeout=45) as response:
    results = json.load(response)["results"]
print(queries, results)
if len(results) != len(queries) or any(r.get("vulns") or r.get("next_page_token") for r in results):
    raise SystemExit("Review action dependencies")

# Validate the actual CycloneDX document and keep unsupported components visible.
if Path("build/bom.cdx.json").exists():
    bom = json.loads(Path("build/bom.cdx.json").read_text())
    commits = {q["commit"] for q in queries}
    inventory = {entry["version"] for entry in bom["components"] if entry.get("purl", "").startswith("pkg:github/")}
    if commits != inventory or bom["dependencies"] != [{"ref": "apk", "dependsOn": []}]:
        raise SystemExit("SBOM and build inputs disagree")
    coverage = {"commit_queries": queries, "results": results,
                "unsupported": [c["name"] for c in bom["components"] if c["version"] not in commits]}
    print(coverage)
    Path("build/osv.json").write_text(json.dumps(coverage, indent=2))
