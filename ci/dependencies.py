"""Check GitHub Actions, locked crates and Kotlin artifacts against OSV."""
from pathlib import Path
import json
import re
import tomllib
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
for package in tomllib.loads(Path("Cargo.lock").read_text())["package"]:
    if package["name"] == "phoneuse":
        continue
    if package.get("source") != "registry+https://github.com/rust-lang/crates.io-index" or not package.get("checksum"):
        raise SystemExit("Unreviewed Cargo source")
    queries.append({"package": {"ecosystem": "crates.io", "name": package["name"]}, "version": package["version"]})
for line in Path("ci/kotlin.sha256").read_text().splitlines():
    name, version = line.split()[1].removesuffix(".jar").rsplit("-", 1)
    group = {"annotations": "org.jetbrains", "kotlinx-coroutines-core-jvm": "org.jetbrains.kotlinx"}.get(name, "org.jetbrains.kotlin")
    queries.append({"package": {"ecosystem": "Maven", "name": f"{group}:{name}"}, "version": version})
queries.append({"package": {"ecosystem": "Maven", "name": "io.github.webrtc-sdk:android"}, "version": "150.7871.10"})
req = urllib.request.Request("https://api.osv.dev/v1/querybatch",
        json.dumps({"queries": queries}).encode(), {"Content-Type": "application/json"})
with urllib.request.urlopen(req, timeout=45) as response:
    results = json.load(response)["results"]
print("OSV lookups", len(queries))
for query, result in zip(queries, results):
    if result:
        print(query, result)
if len(results) != len(queries) or any(r.get("vulns") or r.get("next_page_token") for r in results):
    raise SystemExit("Review dependencies")
