"""Fail closed on unreviewed app dependencies, network APIs and APK contents."""
import os
from pathlib import Path
import re
import subprocess
import sys
import zipfile

tools = Path(os.getenv("SDK", "build/sdk")) / "android-15"
urls = {
    "https://api.openai.com/v1/chat/completions",
    "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
}
forbidden = r"ClassLoader|forName|loadLibrary|Runtime[.;]|ProcessBuilder|WebView|Socket|DexFile|android[./]util[./]Log|DownloadManager|PackageInstaller|TrustManager|HostnameVerifier|setSSLSocketFactory|addJavascriptInterface|Firebase|Crashlytics|Analytics"

def require(ok, message):
    if not ok:
        raise SystemExit(message)

def inspect(text):
    require(not re.search(forbidden, text), "Restricted API or SDK detected")
    require(set(re.findall(r'(?:https?|wss?)://[^"\s]+', text)) == urls, "Unexpected endpoint")
    require(text.count(".openConnection") == 1, "Expected one network entry point")

src = Path("app/src/main")
inputs = [p for p in Path("app").rglob("*") if p.is_file()]
require(all(p.suffix in {".xml", ".java"} and not p.is_symlink() for p in inputs), "Unexpected build input")
java = [p for p in inputs if p.suffix == ".java"]
require(sorted(p.stem for p in java) == ["Agent", "Gate", "MainActivity", "Provider", "Routine", "Screen", "Steps"], "Review new sources")
inspect("\n".join(p.read_text() for p in java))
require(".openConnection" in (src / "java/com/phoneuse/hardened/Provider.java").read_text(), "Gateway missing")
print("Source policy passed. No packaged runtime dependencies declared.")
for apk in sys.argv[1:]:
    def dump(*args):
        return subprocess.check_output([tools/"aapt", "dump", *args], text=True)

    with zipfile.ZipFile(apk) as z:
        names = z.namelist()
        require(len(names) == len(set(names)), "Duplicate entries")
        for name in names:
            require(re.fullmatch(r"AndroidManifest.xml|classes.dex|resources.arsc|res/[A-Za-z0-9_/$-]+\.xml|META-INF/(SMOKE\.(SF|RSA)|MANIFEST.MF)", name), "Unexpected APK entry " + name)
        dex = z.read("classes.dex")
        Path("build/audit.dex").write_bytes(dex)
    code = subprocess.check_output([tools/"dexdump", "-d", "build/audit.dex"], text=True)
    inspect(code)
    classes = re.findall(r"Class descriptor\s+:\s+'([^']+)'", code)
    require(classes and all(re.fullmatch(r"Lcom/phoneuse/hardened/(Agent|Gate|MainActivity|Screen|Provider|Routine|Steps)(\$[^/]*)?;", c) for c in classes), "Unknown DEX classes")
    permissions = dump("permissions", apk).splitlines()
    require(permissions == ["package: com.phoneuse.hardened", "uses-permission: name='android.permission.INTERNET'", "uses-permission: name='android.permission.ACCESS_NETWORK_STATE'", "uses-permission: name='android.permission.RECEIVE_BOOT_COMPLETED'"], "Permission change")
    manifest = dump("xmltree", apk, "AndroidManifest.xml")
    require(re.findall(r"E: (activity-alias|activity|service|receiver|provider) ", manifest) == ["activity", "service", "service"], "Unexpected component")
    require("android.permission.BIND_ACCESSIBILITY_SERVICE" in manifest and "android.permission.BIND_JOB_SERVICE" in manifest and "debuggable" not in manifest, "Component policy")
    service = dump("xmltree", apk, "res/xml/accessibility_config.xml")
    require("android:accessibilityEventTypes" not in service, "Unexpected accessibility events")
    require(re.search(r"android:accessibilityFlags.*=\(type 0x11\)0x100$", service, re.M),
            "Only the accessibility shortcut flag permitted")
    network = dump("xmltree", apk, "res/xml/network_security_config.xml")
    for attribute in ("canPerformGestures", "canTakeScreenshot", "allowBackup", "usesCleartextTraffic", "cleartextTrafficPermitted"):
        require(re.search(attribute + r".*=\(type 0x12\)0x0$", manifest + service + network, re.M), attribute)
    require("domain-config" not in network and network.count("E: certificates") == 1 and 'src="system"' in network, "Trust policy")
    print(apk, "verified", len(classes), "DEX classes, approved permissions, system TLS, no native libraries")
