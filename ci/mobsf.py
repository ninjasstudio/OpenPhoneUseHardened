"""Runs inside a network-disabled MobSF container. No external uploads."""
import json
import os
import time
import urllib.request
import urllib.parse
import uuid

def post(method, data):
    headers = {'Authorization': os.environ['MOBSF_API_KEY']}
    if method == 'upload':
        boundary = uuid.uuid4().hex
        headers['Content-Type'] = 'multipart/form-data; boundary=' + boundary
        body = (f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="input.apk"\r\n'
                'Content-Type: application/vnd.android.package-archive\r\n\r\n').encode()
        body += open('/tmp/input.apk', 'rb').read() + f'\r\n--{boundary}--\r\n'.encode()
    else:
        body = urllib.parse.urlencode(data).encode()
    req = urllib.request.Request('http://127.0.0.1:8000/api/v1/' + method, body, headers)
    with urllib.request.urlopen(req, timeout=600) as r:
        return json.load(r)

for attempt in range(90):
    try:
        info = post('upload', {})
        break
    except urllib.error.URLError:
        if attempt == 89:
            raise
        time.sleep(2)
post('scan', info)
report = post('report_json', {'hash': info['hash']})
with open('/tmp/report.json', 'w') as out:
    json.dump(report, out)
