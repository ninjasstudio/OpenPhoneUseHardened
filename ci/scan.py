"""Fail closed on unreviewed app dependencies, network APIs and APK contents."""
import os
import hashlib
import io
from pathlib import Path
import re
import subprocess
import sys
import zipfile

tools = Path(os.getenv("SDK", "build/sdk")) / "android-15"
urls = {
    "https://api.openai.com/v1/responses",
    "https://api.openai.com/v1/live/sessions",
    "https://api.openai.com/v1/chat/completions",
    "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
}
forbidden = r"ClassLoader|forName|loadLibrary|Runtime[.;]|ProcessBuilder|WebView|Socket|DexFile|android[./]util[./]Log|DownloadManager|PackageInstaller|TrustManager|HostnameVerifier|setSSLSocketFactory|addJavascriptInterface|Firebase|Crashlytics|Analytics"

def require(ok, message):
    if not ok:
        raise SystemExit(message)

def inspect_android(text, dex=False):
    if dex:
        # Kotlin probes Android SDK and the optional reflection implementation.
        text = re.sub(r'"kotlin\.reflect\.jvm\.internal\.ReflectionFactoryImpl" // string@[0-9a-f]+\n[^\n]*Ljava/lang/Class;\.forName:', '', text)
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

def inspect_native(path, data, rtc=False):
    require(path.read_bytes() == data, "APK does not match built Rust library")
    if not rtc:
        inspect_rust(path, data)
    if path.parent.name in {"arm64-v8a", "x86_64"}:
        headers = subprocess.check_output(["readelf", "-Wl", path], text=True)
        loads = [line.split()[-1] for line in headers.splitlines() if line.strip().startswith("LOAD ")]
        require(loads and all(int(a, 16) >= 16384 for a in loads), "ELF alignment")

def inspect_rust(path, data):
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
inputs = [p for p in Path("app").rglob("*") if p.is_file()]
require(all(p.suffix in {".xml", ".kt"} and not p.is_symlink() for p in inputs), "Unexpected build input")
kotlin = [p for p in inputs if p.suffix == ".kt"]
require(sorted(p.stem for p in kotlin) == ["Core", "LivePeer", "LiveService", "MainActivity", "Native", "Provider", "Routine", "Screen", "Vault"], "Review Android sources")
inspect_android("\n".join(p.read_text() for p in kotlin))
require(".openConnection" in Path("app/src/main/kotlin/com/phoneuse/hardened/Provider.kt").read_text(), "Gateway missing")
rust = sorted(Path("src").rglob("*.rs"))
require([p.name for p in rust] == ["history.rs", "lib.rs", "openai.rs", "plan.rs", "tests.rs"] and not Path("build.rs").exists(), "Review Rust sources")
source = "\n".join(p.read_text() for p in rust)
require(set(re.findall(r'(?:https?|wss?)://[^"\s]+', source)) == urls, "Unexpected endpoint")
require(not re.search(r'std::(net|process|fs)|TcpStream|UdpSocket|unsafe\s*\{|include!\(', source), "Restricted Rust API")
libs = {f"lib/{abi}/libphoneuse.so" for abi in ["arm64-v8a", "armeabi-v7a", "x86", "x86_64"]}
rtc_libs = {name.replace("libphoneuse.so","libjingle_peerconnection_so.so") for name in libs}
print("Rust and Kotlin source policy passed.")
if sys.argv[1:]:
    archive = Path("build/rtc/sdk.aar")
    require(hashlib.sha256(archive.read_bytes()).hexdigest() == Path("ci/webrtc.sha256").read_text().split()[0], "Unreviewed WebRTC archive")
    rtc = zipfile.ZipFile(archive)
    jar = rtc.read("classes.jar")
    require(jar == Path("build/rtc/classes.jar").read_bytes(), "Unexpected WebRTC classes")
    rtc_classes = set(zipfile.ZipFile(io.BytesIO(jar)).namelist())
for apk in sys.argv[1:]:
    def dump(*args):
        return subprocess.check_output([tools/"aapt", "dump", *args], text=True)

    with zipfile.ZipFile(apk) as z:
        names = z.namelist()
        require(len(names) == len(set(names)), "Duplicate entries")
        require((libs | rtc_libs).issubset(names), "Missing ABI")
        for name in libs | rtc_libs:
            require(z.getinfo(name).compress_type == zipfile.ZIP_STORED, "Compressed library")
            data = z.read(name)
            if name in rtc_libs:
                require(data == rtc.read("jni/" + name[4:]), "Unexpected WebRTC binary")
            inspect_native(Path("build") / name, data, name in rtc_libs)
        for name in set(names) - libs - rtc_libs:
            require(re.fullmatch(r"AndroidManifest.xml|classes.dex|resources.arsc|res/[A-Za-z0-9_/$-]+\.xml|META-INF/(NOTICE|SMOKE\.(SF|RSA)|MANIFEST.MF)", name), "Unexpected APK entry " + name)
        require(z.read("META-INF/NOTICE") == Path("THIRD_PARTY_NOTICES.txt").read_bytes(), "Missing notices")
        dex = z.read("classes.dex")
        Path("build/audit.dex").write_bytes(dex)
    code = subprocess.check_output([tools/"dexdump", "-d", "build/audit.dex"], text=True)
    # The SDK has its own socket, logging and native loader code. Limit that
    # exception to classes from the digest-checked archive and R8 companions.
    app_code = []
    for section in re.split(r"(?m)^Class #", code):
        match = re.search(r"Class descriptor\s+:\s+'L(org/(?:webrtc|jni_zero)/[^']+);'", section)
        if match:
            name = re.sub(r"(\$\$ExternalSyntheticLambda\d+|-IA)$", "", match[1])
            require(name + ".class" in rtc_classes, "Unexpected WebRTC class")
        else:
            app_code.append(section)
    inspect_android("\n".join(app_code), dex=True)
    subprocess.run([tools/"zipalign", "-c", "-P", "16", "4", apk], check=True)
    classes = re.findall(r"Class descriptor\s+:\s+'([^']+)'", code)
    require(classes and all(re.fullmatch(r"L(?:com/phoneuse/hardened/(Core|CoreKt|LivePeer|LiveService|MainActivity|Native|PhoneUse|Screen|Provider|Routine|Vault)(\$[^/]*)?|kotlin/[\w/$]+|org/(?:webrtc|jni_zero)/[\w/$-]+);", c) for c in classes), "Unknown DEX classes")
    # Native entry points can be looked up by string during JNI_OnLoad.
    missing = {name for name in rtc_classes if name.endswith(".class")} - {c[1:-1] + ".class" for c in classes}
    require(not missing, f"Missing WebRTC JNI classes: {sorted(missing)}")
    permissions = dump("permissions", apk).splitlines()
    allowed = ["INTERNET", "ACCESS_NETWORK_STATE", "RECEIVE_BOOT_COMPLETED", "RECORD_AUDIO",
               "MODIFY_AUDIO_SETTINGS", "POST_NOTIFICATIONS", "FOREGROUND_SERVICE",
               "FOREGROUND_SERVICE_MICROPHONE", "FOREGROUND_SERVICE_MEDIA_PROJECTION"]
    require(permissions == ["package: com.phoneuse.hardened"] +
            [f"uses-permission: name='android.permission.{name}'" for name in allowed], "Permission change")
    manifest = dump("xmltree", apk, "AndroidManifest.xml")
    require(re.findall(r"E: (activity-alias|activity|service|receiver|provider) ", manifest) == ["activity", "service", "service", "service"], "Unexpected component")
    live = manifest.split("E: service")[1]
    require('".LiveService"' in live and re.search(r"android:exported.*0x0$", live, re.M)
            and re.search(r"android:foregroundServiceType.*0xa0$", live, re.M), "Live service policy")
    require("android.permission.BIND_ACCESSIBILITY_SERVICE" in manifest and "android.permission.BIND_JOB_SERVICE" in manifest and "debuggable" not in manifest, "Component policy")
    service = dump("xmltree", apk, "res/xml/accessibility_config.xml")
    network = dump("xmltree", apk, "res/xml/network_security_config.xml")
    for attribute in ("canPerformGestures", "canTakeScreenshot", "allowBackup", "usesCleartextTraffic", "cleartextTrafficPermitted"):
        require(re.search(attribute + r".*=\(type 0x12\)0x0$", manifest + service + network, re.M), attribute)
    require("domain-config" not in network and network.count("E: certificates") == 1 and 'src="system"' in network, "Trust policy")
    print(apk, "verified", len(classes), "DEX classes, approved permissions, system TLS, four Rust and four pinned WebRTC libraries")
