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

def inspect_android(text, dex=False):
    if dex:
        # R8 retains Kotlin's SDK_INT compatibility check and charset lookups.
        text = re.sub(r'"android\.os\.Build\$VERSION" // string@[0-9a-f]+\n[^\n]*Ljava/lang/Class;\.forName:', '', text)
        text = text.replace("Ljava/nio/charset/Charset;.forName:", "").replace('"forName(...)"', '')
        load = r'"phoneuse" // string@[0-9a-f]+\n[^\n]*Ljava/lang/System;\.loadLibrary:'
        text, count = re.subn(load, "", text)
    else:
        count = text.count('System.loadLibrary("phoneuse")')
        text = text.replace('System.loadLibrary("phoneuse")', '')
    require(count == 1, "Expected one fixed JNI library")
    require(not re.search(forbidden, text), "Restricted API or SDK detected")
    require(not re.search(r'(?:https?|wss?)://', text), "Endpoint outside Rust")
    require(text.count(".openConnection") == 1, "Expected one network entry point")

def inspect_native(path, data):
    require(path.read_bytes() == data, "APK does not match built Rust library")
    for endpoint in urls:
        require(endpoint.encode() in data, "Missing native endpoint")
        data = data.replace(endpoint.encode(), b"")
    data = data.replace(b"https://android.googlesource.com/toolchain/llvm-project", b"")
    require(not re.search(rb'(?:https?|wss?)://', data), "Unexpected native endpoint")
    symbols = subprocess.check_output(["nm", "-D", path], text=True)
    require(not re.search(r'\b(socket|connect|getaddrinfo|sendto|dlopen|dlsym|execve|system)\b', symbols), "Restricted native API")
    require(re.findall(r'Java_\w+', symbols) == ["Java_com_phoneuse_hardened_Native_dispatch"], "Unexpected JNI exports")
    dynamic = subprocess.check_output(["readelf", "-d", path], text=True)
    require(set(re.findall(r'NEEDED.*\[(.+?)\]', dynamic)) <= {"libc.so", "libdl.so"}, "Unexpected shared dependency")
    if path.parent.name in {"arm64-v8a", "x86_64"}:
        headers = subprocess.check_output(["readelf", "-Wl", path], text=True)
        loads = [line.split()[-1] for line in headers.splitlines() if line.strip().startswith("LOAD ")]
        require(loads and all(int(a, 16) >= 16384 for a in loads), "ELF alignment")

inputs = [p for p in Path("app").rglob("*") if p.is_file()]
require(all(p.suffix in {".xml", ".kt"} and not p.is_symlink() for p in inputs), "Unexpected build input")
kotlin = [p for p in inputs if p.suffix == ".kt"]
require(sorted(p.stem for p in kotlin) == ["Core", "MainActivity", "Native", "Provider", "Routine", "Screen", "Vault"], "Review Android sources")
inspect_android("\n".join(p.read_text() for p in kotlin))
require(".openConnection" in Path("app/src/main/kotlin/com/phoneuse/hardened/Provider.kt").read_text(), "Gateway missing")
rust = sorted(Path("src").rglob("*.rs"))
require([p.name for p in rust] == ["history.rs", "lib.rs", "plan.rs", "tests.rs"] and not Path("build.rs").exists(), "Review Rust sources")
source = "\n".join(p.read_text() for p in rust)
require(set(re.findall(r'(?:https?|wss?)://[^"\s]+', source)) == urls, "Unexpected endpoint")
require(not re.search(r'std::(net|process|fs)|TcpStream|UdpSocket|unsafe\s*\{|include!\(', source), "Restricted Rust API")
libs = {f"lib/{abi}/libphoneuse.so" for abi in ["arm64-v8a", "armeabi-v7a", "x86", "x86_64"]}
print("Rust and Kotlin source policy passed.")
for apk in sys.argv[1:]:
    def dump(*args):
        return subprocess.check_output([tools/"aapt", "dump", *args], text=True)

    with zipfile.ZipFile(apk) as z:
        names = z.namelist()
        require(len(names) == len(set(names)), "Duplicate entries")
        require(libs.issubset(names), "Missing ABI")
        for name in libs:
            require(z.getinfo(name).compress_type == zipfile.ZIP_STORED, "Compressed library")
            inspect_native(Path("build") / name, z.read(name))
        for name in set(names) - libs:
            require(re.fullmatch(r"AndroidManifest.xml|classes.dex|resources.arsc|res/[A-Za-z0-9_/$-]+\.xml|META-INF/(SMOKE\.(SF|RSA)|MANIFEST.MF)", name), "Unexpected APK entry " + name)
        dex = z.read("classes.dex")
        Path("build/audit.dex").write_bytes(dex)
    code = subprocess.check_output([tools/"dexdump", "-d", "build/audit.dex"], text=True)
    inspect_android(code, dex=True)
    subprocess.run([tools/"zipalign", "-c", "-P", "16", "4", apk], check=True)
    classes = re.findall(r"Class descriptor\s+:\s+'([^']+)'", code)
    require(classes and all(re.fullmatch(r"L(?:com/phoneuse/hardened/(Core|CoreKt|MainActivity|Native|PhoneUse|Screen|Provider|Routine|Vault)(\$[^/]*)?|kotlin/[\w/$]+);", c) for c in classes), "Unknown DEX classes")
    permissions = dump("permissions", apk).splitlines()
    require(permissions == ["package: com.phoneuse.hardened", "uses-permission: name='android.permission.INTERNET'", "uses-permission: name='android.permission.ACCESS_NETWORK_STATE'", "uses-permission: name='android.permission.RECEIVE_BOOT_COMPLETED'"], "Permission change")
    manifest = dump("xmltree", apk, "AndroidManifest.xml")
    require(re.findall(r"E: (activity-alias|activity|service|receiver|provider) ", manifest) == ["activity", "service", "service"], "Unexpected component")
    require("android.permission.BIND_ACCESSIBILITY_SERVICE" in manifest and "android.permission.BIND_JOB_SERVICE" in manifest and "debuggable" not in manifest, "Component policy")
    service = dump("xmltree", apk, "res/xml/accessibility_config.xml")
    network = dump("xmltree", apk, "res/xml/network_security_config.xml")
    for attribute in ("canPerformGestures", "canTakeScreenshot", "allowBackup", "usesCleartextTraffic", "cleartextTrafficPermitted"):
        require(re.search(attribute + r".*=\(type 0x12\)0x0$", manifest + service + network, re.M), attribute)
    require("domain-config" not in network and network.count("E: certificates") == 1 and 'src="system"' in network, "Trust policy")
    print(apk, "verified", len(classes), "DEX classes, approved permissions, system TLS, four reviewed native builds")
