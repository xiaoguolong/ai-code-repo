#!/usr/bin/env bash
# Week 33 真机复验：重试 20 页作业（job 4c2f6e36），验证 pageCount=20 / 分批=3 / 指标
set -uo pipefail
JOB="${1:-4c2f6e36-1a38-4618-b172-da40f5212cf8}"
python3 - "$JOB" <<'PY'
import json, sys, time, urllib.request

BASE = "http://127.0.0.1:8081"
def call(m, p, b=None, t=None):
    h = {"Content-Type": "application/json"}
    if t:
        h["satoken"] = t
    d = json.dumps(b).encode() if b is not None else None
    r = urllib.request.Request(BASE + p, data=d, headers=h, method=m)
    with urllib.request.urlopen(r, timeout=600) as resp:
        return json.load(resp)

token = call("POST", "/api/v1/auth/login", {"username": "admin", "password": "admin123"})["data"]["token"]
job = sys.argv[1]
call("POST", f"/api/v1/ingest-jobs/{job}/retry", t=token)
print("retry submitted")
detail = None
for _ in range(400):
    detail = call("GET", f"/api/v1/ingest-jobs/{job}", t=token)["data"]
    if detail["status"] in ("SUCCEEDED", "FAILED", "CANCELLED"):
        break
    time.sleep(3)
print("status:", detail["status"], "pages:", detail["pageCount"], "chunks:", detail["chunkCount"],
      "error:", detail["errorMessage"])
for s in detail["steps"]:
    print(f"  {s['stepKey']:6s} {s['status']:9s} {s['durationMs']:>7}ms ptok={s['promptTokens']} ctok={s['completionTokens']} | {s['outputSummary']}")
ok = (detail["status"] == "SUCCEEDED" and detail["pageCount"] == 20 and detail["chunkCount"] > 0
      and any("分批=3" in s["outputSummary"] for s in detail["steps"]))
print("RESULT", "PASS" if ok else "FAIL")
PY
echo "--- metrics ---"
curl -s http://127.0.0.1:8081/actuator/prometheus | grep -E '^ingest_(job_total|step_duration_seconds_count)' | head -8
