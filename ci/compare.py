"""The APK signature block may change. Every packaged file must be byte-identical."""
from sys import argv
from zipfile import ZipFile

with ZipFile(argv[1]) as before, ZipFile(argv[2]) as after:
    entries = before.namelist()
    if len(set(entries)) != len(entries) or entries != after.namelist():
        raise SystemExit("APK entry list changed")
    for name in entries:
        if before.read(name) != after.read(name):
            raise SystemExit("Payload changed in " + name)
    print("Verified manifest, DEX and resources, identical", len(entries), "entries")
