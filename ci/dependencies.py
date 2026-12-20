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
