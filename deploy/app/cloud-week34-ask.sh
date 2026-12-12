#!/usr/bin/env bash
# =============================================================================
# 只读：向「项目原理与文档」知识库提问（验证检索问答链路）
# 问题来源：$QUESTION，或文件 /tmp/agent-docs/question.txt（推荐，免引号转义）
# 用法：
#   remote.ps1 -Put "question.txt /tmp/agent-docs/question.txt"
#   remote.ps1 -Script .\deploy\app\cloud-week34-ask.sh
#   （每问一次会新增一条 knowledge-qa 执行记录，消耗 token）
# =============================================================================
set -uo pipefail

if [ -z "${QUESTION:-}" ] && [ -s /tmp/agent-docs/question.txt ]; then
  QUESTION="$(cat /tmp/agent-docs/question.txt)"
fi
QUESTION="${QUESTION:-这个项目的 Agent 运行分为哪几个阶段？}"
KB_NAME="${KB_NAME:-项目原理与文档}"
ADMIN_USER="${ADMIN_USER:-admin}"
ADMIN_PASS="${ADMIN_PASS:-admin123}"

python3 - "$QUESTION" "$KB_NAME" "$ADMIN_USER" "$ADMIN_PASS" <<'PY'
import json
import sys
import urllib.error
import urllib.request

question, kb_name, user, pwd = sys.argv[1:5]
ent, platform = 'http://127.0.0.1:8081', 'http://127.0.0.1:8084'


def call(base, method, path, body=None, token=None, timeout=300):
    data = json.dumps(body, ensure_ascii=False).encode('utf-8') if body is not None else None
    req = urllib.request.Request(base + path, data=data, method=method)
    req.add_header('Content-Type', 'application/json; charset=utf-8')
    if token:
        req.add_header('Authorization', 'Bearer ' + token) if base == platform else req.add_header('satoken', token)
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode('utf-8'))


ent_token = call(ent, 'POST', '/api/v1/auth/login', {'username': user, 'password': pwd})['data']['token']
kbs = call(ent, 'GET', '/api/v1/knowledge-bases', token=ent_token)['data']
kb = next((k for k in kbs if k['name'] == kb_name), None)
if kb is None:
    print(f'FAIL knowledge base not found: {kb_name}')
    sys.exit(1)

plat_token = call(platform, 'POST', '/api/v1/platform/auth/login',
                  {'username': user, 'password': pwd})['data']['token']
record = call(platform, 'POST', '/api/v1/platform/agents/knowledge-qa/runs',
              {'input': {'knowledgeBaseId': kb['id'], 'question': question}}, token=plat_token)['data']
out = json.loads(record['outputJson'])
print(f'question: {question}')
print(f"status={record['status']} model={record['model']} tokens={record['usage']['totalTokens']} "
      f"hitCount={out.get('hitCount')} citations={len(out.get('citations') or [])} degraded={out.get('degraded')}")
print('--- answer ---')
print(out.get('answer'))
PY
