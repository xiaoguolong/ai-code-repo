#!/usr/bin/env bash
# 对历史作业只重清洗/切片（不重跑 OCR），并验证分块内容
set -uo pipefail
JOB=a9711f06-0d4e-4eda-ab68-4ba32bb5ed41
python3 - "$JOB" <<'PY'
import json, sys, time, urllib.request

BASE = "http://127.0.0.1:8081"
def call(m, p, b=None, t=None):
    h = {"Content-Type": "application/json"}
    if t:
        h["satoken"] = t
    d = json.dumps(b).encode() if b is not None else None
    r = urllib.request.Request(BASE + p, data=d, headers=h, method=m)
    with urllib.request.urlopen(r, timeout=60) as resp:
        return json.load(resp)

token = call("POST", "/api/v1/auth/login", {"username": "admin", "password": "admin123"})["data"]["token"]
job = sys.argv[1]
call("POST", f"/api/v1/ingest-jobs/{job}/reprocess", t=token)
print("reprocess submitted")
detail = None
for _ in range(120):
    detail = call("GET", f"/api/v1/ingest-jobs/{job}", t=token)["data"]
    if detail["status"] in ("SUCCEEDED", "FAILED", "CANCELLED"):
        break
    time.sleep(3)
print("status:", detail["status"], "chunks:", detail["chunkCount"], "err:", detail["errorMessage"])
chunks = [] if detail["status"] != "SUCCEEDED" else call(
    "GET", f"/api/v1/knowledge-bases/1/documents/{detail['documentId']}/chunks", t=token)["data"]
print("chunk count:", len(chunks))
for c in chunks[:3]:
    print(f"  #{c['chunkIndex']} ({c['chars']}):", c["content"][:70].replace("\n", " "))
ok = detail["status"] == "SUCCEEDED" and chunks and not chunks[0]["content"].startswith("我们需要")
print("REPROCESS", "PASS" if ok else "FAIL")
PY
