import hashlib, json
from pathlib import Path
r = json.loads(Path('build/mobsf.json').read_text())
if r['package_name'] != 'com.phoneuse.hardened' or r['sha256'] != hashlib.sha256(Path('build/test.apk').read_bytes()).hexdigest():
    raise SystemExit('Unexpected MobSF input')
# These services must be bound by Android. Check both platform protections on-device too.
reviewed = {
    "Base config is configured to trust system certificates",
    *(f"Service (.{name}) is Protected by a permission, but the protection level of the permission should be checked. Permission: android.permission.{permission} [android:exported=true]"
      for name, permission in (("Screen", "BIND_ACCESSIBILITY_SERVICE"), ("Routine", "BIND_JOB_SERVICE")))
}
warnings = {x['title'] for x in r['appsec']['warning']}
if r['appsec']['high'] or warnings - reviewed:
    raise SystemExit("New MobSF issues: " + str(warnings - reviewed) + str(r['appsec']['high']))
if r["secrets"] or r["trackers"]["detected_trackers"] or not r["trackers"]["total_trackers"]:
    raise SystemExit("Unexpected tracking or secret finding")
if set(r["domains"]) != {"api.openai.com", "generativelanguage.googleapis.com"}:
    raise SystemExit("Unexpected domain inventory")
if not r["code_analysis"]["findings"] or r["binary_analysis"] or r["file_analysis"]:
    raise SystemExit("Incomplete scan or unexpected binary finding")
print("MobSF", r["version"], "no high findings, secrets or trackers. Reviewed warnings:", sorted(warnings))
