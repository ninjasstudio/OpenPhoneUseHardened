"""CycloneDX build inventory. The release has no Maven/Gradle runtime artifacts."""
import hashlib
import json
import os
import re
import shutil
import subprocess
from pathlib import Path

sdk = Path(os.environ.get("SDK", "build/sdk"))
java = Path(shutil.which("javac")).resolve().parents[1]
components = []

def digest(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()

def component(name, version, source=None, kind="application", **fields):
    item = {"type": kind, "bom-ref": name, "name": name, "version": version,
            "scope": "excluded", **fields}
    if source:
        item["hashes"] = [{"alg": "SHA-256", "content": digest(source)}]
    components.append(item)

component("android-build-tools", "35.0.0", sdk / "build-tools_r35_linux.zip")
component("android-platform", "35-r2", sdk / "platform-35_r02.zip", "platform")
component("openjdk", re.search(r'JAVA_RUNTIME_VERSION="([^"]+)"', (java/"release").read_text())[1],
          java/"lib/modules", "platform")
component("zip", subprocess.check_output(["zip", "-v"], text=True).splitlines()[1], shutil.which("zip"))
for name in ("aapt2", "zipalign", "lib/d8.jar", "lib/apksigner.jar"):
    component(name, "35.0.0", sdk/"android-15"/name)
for name, commit in sorted(set(re.findall(r"uses:\s+([\w./-]+)@([a-f0-9]{40})",
                                        Path(".github/workflows/privacy.yml").read_text()))):
    component(name, commit, purl=f"pkg:github/{name}@{commit}")
image = re.search(r"@sha256:([a-f0-9]{64})", Path("ci/mobsf.sh").read_text())[1]
component("MobSF", "4.7.2", kind="container", hashes=[{"alg":"SHA-256", "content":image}])
root = {"type":"application","bom-ref":"apk","name":"com.phoneuse.hardened",
        "version":os.environ["GITHUB_SHA"], "hashes":[{"alg":"SHA-256","content":digest("build/unsigned.apk")}]}
bom = {"bomFormat":"CycloneDX","specVersion":"1.5","version":1,
       "metadata":{"component":root}, "components":components,
       "dependencies":[{"ref":"apk","dependsOn":[]}]}
Path("build/bom.cdx.json").write_text(json.dumps(bom, indent=2))
