#!/usr/bin/env bash
# =============================================================================
# 把项目文档录进企业知识库，并导入平台绑定（供「知识库问答 Agent」检索）
#
# 前置：文档已上传到 /tmp/agent-docs/*.md（见 docs/deploy/week-34-ops.md 第 8 节）
# 用法：powershell -NoProfile -ExecutionPolicy Bypass -File .\remote.ps1 -Script .\deploy\app\cloud-week34-seed-agent-docs.sh
# 演示默认账号 admin/admin123；生产请改密码或用 ADMIN_USER/ADMIN_PASS 覆盖。
# 幂等：知识库按名字复用；同名文档重复入库会新增 document（内容相同则新增切片，不影响检索）
# 输出：每个文档的 chunkCount / documentId，最后导入平台绑定并跑一次知识库问答自检
# =============================================================================
set -uo pipefail

ENT=http://127.0.0.1:8081
PLATFORM=http://127.0.0.1:8084
DOCS=/tmp/agent-docs
KB_NAME="${KB_NAME:-项目原理与文档}"
ADMIN_USER="${ADMIN_USER:-admin}"
ADMIN_PASS="${ADMIN_PASS:-admin123}"
QUESTION="${QUESTION:-这个项目的 Agent 运行分为哪几个阶段？各自做什么？}"

python3 - "$ENT" "$PLATFORM" "$DOCS" "$KB_NAME" "$ADMIN_USER" "$ADMIN_PASS" "$QUESTION" <<'PY'
import glob
import json
import os
import sys
import time
import urllib.error
import urllib.request

ent, platform, docs_dir, kb_name, user, pwd, question = sys.argv[1:8]

DISPLAY = {
    'project-overview.md': '项目总览：医疗 SaaS AI Agent 平台.md',
    'agent-internals.md': 'Agent 运行原理：一次运行的完整链路.md',
    'week-32.md': 'W32：PDF-OCR 入库 + 节点视图.md',
    'week-33.md': 'W33：分批 OCR 与可观测.md',
    'week-34.md': 'W34：额度耗尽自动重试.md',
    'week-34-api.md': 'W34：接口与字段变化.md',
    'week-34-ops.md': 'W34：运维与验收.md',
}


def call(base, method, path, body=None, token=None, timeout=900):
    data = json.dumps(body, ensure_ascii=False).encode('utf-8') if body is not None else None
    req = urllib.request.Request(base + path, data=data, method=method)
    req.add_header('Content-Type', 'application/json; charset=utf-8')
    if token:
        # 平台用 Authorization: Bearer（sa-token token-name=Authorization）；企业用 satoken
        if base == platform:
            req.add_header('Authorization', 'Bearer ' + token)
        else:
            req.add_header('satoken', token)
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode('utf-8'))


def try_call(base, method, path, body=None, token=None, timeout=900):
    try:
        return call(base, method, path, body, token, timeout), None
    except urllib.error.HTTPError as ex:
        return None, f'HTTP {ex.code}: {ex.read().decode("utf-8", "replace")[:300]}'
    except Exception as ex:  # noqa: BLE001 - 自检脚本要跑完所有项
        return None, str(ex)


def login(base, username, password):
    res, err = try_call(base, 'POST', '/api/v1/auth/login' if base == ent else '/api/v1/platform/auth/login',
                        {'username': username, 'password': password})
    if err:
        print(f'FAIL login {base}: {err}')
        sys.exit(1)
    return res['data']['token']


print('### 1. 企业端登录 + 知识库')
ent_token = login(ent, user, pwd)
kbs, err = try_call(ent, 'GET', '/api/v1/knowledge-bases', token=ent_token)
if err:
    print(f'FAIL list kb: {err}')
    sys.exit(1)
kb = next((k for k in kbs['data'] if k['name'] == kb_name), None)
if kb is None:
    created, err = try_call(ent, 'POST', '/api/v1/knowledge-bases',
                            {'name': kb_name, 'description': '项目原理/周次规格/接口与运维文档，供知识库问答 Agent 检索'},
                            token=ent_token)
    if err:
        print(f'FAIL create kb: {err}')
        sys.exit(1)
    kb = created['data']
    print(f'  created kb id={kb["id"]} name={kb["name"]}')
else:
    print(f'  reuse kb id={kb["id"]} name={kb["name"]}')

print('### 2. 文本入库（同名文档已存在则跳过；FORCE=1 强制重录）')
files = sorted(glob.glob(os.path.join(docs_dir, '*.md')))
if not files:
    print(f'FAIL no docs under {docs_dir}')
    sys.exit(1)
existing = set()
res, err = try_call(ent, 'GET', f'/api/v1/knowledge-bases/{kb["id"]}/documents', token=ent_token)
if err:
    print(f'  WARN list documents: {err}')
else:
    existing = {str(item.get('name')) for item in res['data'] if int(item.get('chunkCount') or 0) > 0}
force = os.environ.get('FORCE', '0') == '1'
ok = 0
skipped = 0
for path in files:
    base_name = os.path.basename(path)
    display = DISPLAY.get(base_name, base_name)
    if display in existing and not force:
        print(f'  SKIP {display}: 已存在（FORCE=1 可重录）')
        skipped += 1
        continue
    content = open(path, encoding='utf-8').read()
    if len(content) > 100000:
        print(f'  SKIP {display}: {len(content)} chars > 100000')
        continue
    started = time.time()
    res, err = try_call(ent, 'POST', f'/api/v1/knowledge-bases/{kb["id"]}/documents',
                        {'name': display, 'content': content}, token=ent_token)
    if err:
        print(f'  FAIL {display}: {err}')
        continue
    data = res['data']
    ok += 1
    print(f'  OK   {display}: chunks={data.get("chunkCount")} doc={data.get("documentId")} '
          f'({len(content)} chars, {time.time() - started:.1f}s)')
print(f'  入库文档 {ok}/{len(files)}（跳过已存在 {skipped}）')

print('### 3. 平台绑定导入 + 对账')
plat_token = login(platform, user, pwd)
res, err = try_call(platform, 'POST', '/api/v1/platform/knowledge-bindings/import', {}, token=plat_token)
if err:
    print(f'  FAIL import: {err}')
else:
    d = res['data']
    print(f'  import: imported={d.get("imported")} updated={d.get("updated")} enterpriseUserId={d.get("enterpriseUserId")}')
res, err = try_call(platform, 'POST', '/api/v1/platform/knowledge-bindings/reconcile', {}, token=plat_token)
if err:
    print(f'  WARN reconcile: {err}')
else:
    d = res['data']
    print(f'  reconcile: checked={d.get("checked")} updated={d.get("updated")} missing={d.get("missing")} failed={d.get("failed")}')
res, err = try_call(platform, 'GET', '/api/v1/platform/knowledge-bindings', token=plat_token)
if err:
    print(f'  WARN list bindings: {err}')
else:
    for item in res['data']['items']:
        if item['knowledgeBaseId'] == kb['id']:
            print(f'  binding: kb={item["knowledgeBaseId"]} name={item["name"]} syncStatus={item["syncStatus"]} enabled={item["enabled"]}')

print('### 4. 知识库问答自检')
res, err = try_call(platform, 'POST', '/api/v1/platform/agents/knowledge-qa/runs',
                    {'input': {'knowledgeBaseId': kb['id'], 'question': question}}, token=plat_token)
if err:
    print(f'  FAIL qa: {err}')
else:
    out = json.loads(res['data']['outputJson'])
    print(f'  question: {question}')
    print(f'  hitCount={out.get("hitCount")} citations={len(out.get("citations") or [])} '
          f'degraded={out.get("degraded")} tokens={res["data"]["usage"]["totalTokens"]}')
    answer = (out.get('answer') or '').replace('\n', ' ')
    print(f'  answer: {answer[:400]}')

print(f'RESULT kb_id={kb["id"]} docs_ok={ok}/{len(files)}')
PY
