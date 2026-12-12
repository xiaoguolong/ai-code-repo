#!/usr/bin/env bash
# 验证 DeepSeek 是否提供 embeddings 接口
set -uo pipefail
set -a; . /opt/ai-code/app/platform/.env; set +a
for MODEL in deepseek-chat deepseek-embedding; do
  echo "--- model=$MODEL"
  curl -s -o /tmp/ds-emb.out -w 'http=%{http_code}\n' --max-time 30 \
    -H "Authorization: Bearer $LLM_API_KEY" -H 'Content-Type: application/json' \
    -d "{\"model\":\"$MODEL\",\"input\":\"hello\"}" \
    "$LLM_BASE_URL/embeddings"
  head -c 300 /tmp/ds-emb.out; echo
done
echo "--- chat 对照"
curl -s -o /dev/null -w 'chat_http=%{http_code}\n' --max-time 30 \
  -H "Authorization: Bearer $LLM_API_KEY" -H 'Content-Type: application/json' \
  -d '{"model":"deepseek-chat","messages":[{"role":"user","content":"hi"}],"max_tokens":5}' \
  "$LLM_BASE_URL/chat/completions"
