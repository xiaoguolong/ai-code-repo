#!/usr/bin/env bash
# 用 v3 PDF 重新入库（文件名 儿童感冒知识库.pdf），入库后打印前两个分块
set -uo pipefail
PDF=/tmp/w32-guide-v3.pdf
[ -s "$PDF" ] || { echo "ERROR: $PDF 缺失"; exit 1; }
python3 - "$PDF" <<'PY'
import json, sys, time, urllib.request, uuid

BASE = "http://127.0.0.1:8081"
def call(method, path, body=None, token=None, ctype="application/json", raw=None):
    headers = {}
    if token:
        headers["satoken"] = token
    data = raw
    if raw is not None:
        headers["Content-Type"] = ctype
    elif body is not None:
        data = json.dumps(body).encode()
        headers["Content-Type"] = ctype
    req = urllib.request.Request(BASE + path, data=data, headers=headers, method=method)
    with urllib.request.urlopen(req, timeout=300) as resp:
        return json.load(resp)

def multipart(field, filename, payload):
    b = "----w32" + uuid.uuid4().hex
    body = (f"--{b}\r\nContent-Disposition: form-data; name=\"{field}\"; filename=\"{filename}\"\r\n"
            f"Content-Type: application/pdf\r\n\r\n").encode() + payload + f"\r\n--{b}--\r\n".encode()
    return body, f"multipart/form-data; boundary={b}"

token = call("POST", "/api/v1/auth/login", {"username": "admin", "password": "admin123"})["data"]["token"]
payload = open(sys.argv[1], "rb").read()
body, ctype = multipart("file", "儿童感冒知识库.pdf", payload)
job = call("POST", "/api/v1/knowledge-bases/1/ingest-jobs", token=token, raw=body, ctype=ctype)["data"]
print("job:", job["jobId"], "duplicate:", job["duplicate"])
detail = None
for _ in range(300):
    detail = call("GET", f"/api/v1/ingest-jobs/{job['jobId']}", token=token)["data"]
    if detail["status"] in ("SUCCEEDED", "FAILED", "CANCELLED"):
        break
    time.sleep(3)
print("status:", detail["status"], "pages:", detail["pageCount"], "chunks:", detail["chunkCount"], "error:", detail["errorMessage"])
for s in detail["steps"]:
    print(f"  {s['stepKey']:6s} {s['status']:9s} {s['durationMs']:>7}ms ptok={s['promptTokens']} ctok={s['completionTokens']}")
chunks = call("GET", f"/api/v1/knowledge-bases/1/documents/{detail['documentId']}/chunks", token=token)["data"]
print("chunk api count:", len(chunks))
for c in chunks[:2]:
    print(f"  #{c['chunkIndex']} ({c['chars']} chars):", c["content"][:80].replace("\n", " "))
ok = detail["status"] == "SUCCEEDED" and len(chunks) == detail["chunkCount"] and chunks and not chunks[0]["content"].startswith("我们需要")
print("CHUNK_RESULT", "PASS" if ok else "FAIL")
PY
