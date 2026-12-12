#!/usr/bin/env bash
set -uo pipefail
python3 - <<'PY'
import json, urllib.request

BASE = "http://127.0.0.1:8081"
def call(method, path, body=None, token=None):
    headers = {"Content-Type": "application/json"}
    if token:
        headers["satoken"] = token
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(BASE + path, data=data, headers=headers, method=method)
    with urllib.request.urlopen(req, timeout=30) as resp:
        return json.load(resp)

token = call("POST", "/api/v1/auth/login", {"username": "admin", "password": "admin123"})["data"]["token"]
docs = call("GET", "/api/v1/knowledge-bases/1/documents", token=token)["data"]
target = next(d for d in docs if d["name"] == "儿童感冒知识库.pdf")
chunks = call("GET", f"/api/v1/knowledge-bases/1/documents/{target['documentId']}/chunks", token=token)["data"]
print("doc:", target["name"], target["documentId"], "chunks:", len(chunks))
for c in chunks[:2]:
    print(f"  #{c['chunkIndex']} ({c['chars']} chars):", c["content"][:60].replace("\n", " "))
PY
