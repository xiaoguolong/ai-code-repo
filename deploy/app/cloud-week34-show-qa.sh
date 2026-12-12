#!/usr/bin/env bash
# 只读：打印最近一次 knowledge-qa 执行的完整答案（排障用）
set -uo pipefail
python3 - <<'PY'
import json, urllib.request
base = 'http://127.0.0.1:8084'

def call(method, path, body=None, token=None, timeout=60):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(base + path, data=data, method=method)
    req.add_header('Content-Type', 'application/json')
    if token:
        req.add_header('Authorization', 'Bearer ' + token)
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode())

login = call('POST', '/api/v1/platform/auth/login', {'username': 'admin', 'password': 'admin123'})
token = login['data']['token']
items = call('GET', '/api/v1/platform/executions', token=token)['data']
qa = [item for item in items if item['agentKey'] == 'knowledge-qa']
print(f'knowledge-qa executions: {len(qa)}')
if qa:
    out = json.loads(qa[0]['outputJson'])
    print('--- answer (full) ---')
    print(out.get('answer'))
    print('--- steps ---')
    for step in out.get('steps') or []:
        print(step)
PY
