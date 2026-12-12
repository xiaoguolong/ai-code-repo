#!/usr/bin/env bash
set -uo pipefail
set -a; . /opt/ai-code/app/platform/.env; set +a
MODEL="${1:-deepseek-chat}"
curl -s --max-time 60 -H "Authorization: Bearer $LLM_API_KEY" -H 'Content-Type: application/json' \
  -d "{\"model\":\"$MODEL\",\"stream\":false,\"max_tokens\":120,\"messages\":[{\"role\":\"system\",\"content\":\"只输出清洗后的 markdown 正文，不要输出分析过程\"},{\"role\":\"user\",\"content\":\"## 标题\n正文：腋温 37.3 度视为发热。\"}]}" \
  "$LLM_BASE_URL/chat/completions" | head -c 600
echo
