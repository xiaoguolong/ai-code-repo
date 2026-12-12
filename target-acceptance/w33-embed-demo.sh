#!/usr/bin/env bash
# 演示：按 500/50 切片 + 调云端 embedding，返回向量维度与前几个分量
set -uo pipefail
set -a; . /opt/ai-code/app/enterprise/.env; set +a
python3 - <<'PY'
import json, os, urllib.request

text = (
    "儿童感冒知识库：普通感冒是鼻病毒、冠状病毒等引起的上呼吸道感染，以鼻塞、流涕、咽痛、咳嗽为主，"
    "多为自限性疾病，病程通常 7-10 天。它与流行性感冒不同：普通感冒全身症状轻、少见高热；"
    "流感起病急、高热、肌肉酸痛明显，可能出现肺炎等并发症。\n\n"
    "家庭护理：保证睡眠、少量多次饮水；生理盐水喷鼻，婴幼儿抬高上半身睡眠；"
    "室内温度 20-24°C、湿度 40%-60%，每日通风 2-3 次。体温 38.5°C 以下且精神好可先观察。\n\n"
    "用药安全：≥2 月龄可用对乙酰氨基酚，≥6 月龄可用布洛芬，按体重计算剂量，间隔 4-6 小时，"
    "24 小时不超过 4 次；不给 4 岁以下儿童使用复方感冒药；不随意使用抗生素。"
)

def chunk(s, size=500, overlap=50):
    out, i = [], 0
    while i < len(s):
        out.append(s[i:i + size])
        if i + size >= len(s):
            break
        i += size - overlap
    return out

chunks = chunk(text)
url = os.environ["EMBEDDING_BASE_URL"].rstrip("/") + "/embeddings"
key = os.environ["EMBEDDING_API_KEY"]
model = os.environ["EMBEDDING_MODEL"]

print("text_chars:", len(text), "chunks:", len(chunks), "model:", model)
for idx, c in enumerate(chunks):
    body = json.dumps({"model": model, "input": c}).encode()
    req = urllib.request.Request(url, data=body, headers={
        "Authorization": "Bearer " + key, "Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=60) as resp:
        data = json.load(resp)
    vec = data["data"][0]["embedding"]
    norm = sum(v * v for v in vec) ** 0.5
    head = [round(v, 6) for v in vec[:6]]
    print(json.dumps({
        "chunk": idx, "chars": len(c), "dim": len(vec),
        "norm": round(norm, 4), "head": head,
        "tail": [round(v, 6) for v in vec[-2:]],
    }, ensure_ascii=False))
PY
