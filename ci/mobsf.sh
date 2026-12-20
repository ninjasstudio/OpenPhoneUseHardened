#!/usr/bin/env bash
set -euo pipefail
image=opensecurity/mobile-security-framework-mobsf@sha256:03343c048aa9991b264ecb6ebe702ef3fece00f17a080001e4371639947cc1c0
container=$(docker run -d --network none --cap-drop ALL --security-opt no-new-privileges --env MOBSF_API_KEY="$(openssl rand -hex 32)" --env MOBSF_VT_ENABLED=0 --env MOBSF_VT_UPLOAD=0 "$image")
trap 'docker rm -f "$container" >/dev/null' EXIT
docker exec -i "$container" sh -c "cat > /tmp/input.apk" < build/test.apk
docker exec -i "$container" python3 - < ci/mobsf.py
docker cp "$container:/tmp/report.json" build/mobsf.json
python3 ci/review_mobsf.py
