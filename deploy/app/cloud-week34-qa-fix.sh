#!/usr/bin/env bash
# =============================================================================
# Week 34 追加：知识库问答质量修复发布
#   1) 平台：部署新 jar（答案清洗 + 上下文带文档名 + 知识库模型可配）
#   2) 配置：平台 PLATFORM_KNOWLEDGE_MODEL=deepseek-chat（非推理模型）
#           企业 INGEST_CLEAN_MODEL=deepseek-chat（W33 P1 收口）
#   3) 重启企业服务使清洗模型生效；失败自动回滚由 remote-deploy.sh 负责
# 前置：平台 jar 已上传到 /tmp/platform.jar.new
# 用法：remote.ps1 -Script .\deploy\app\cloud-week34-qa-fix.sh
# =============================================================================
set -uo pipefail

PLATFORM_ENV=/opt/ai-code/app/platform/.env
ENTERPRISE_ENV=/opt/ai-code/app/enterprise/.env
NEW_JAR=/tmp/platform.jar.new

set_env() {
  local file="$1" key="$2" value="$3"
  if sudo grep -q "^${key}=" "$file"; then
    sudo sed -i "s|^${key}=.*|${key}=${value}|" "$file"
  else
    echo "${key}=${value}" | sudo tee -a "$file" >/dev/null
  fi
}

echo "### 1. 配置"
set_env "$PLATFORM_ENV" PLATFORM_KNOWLEDGE_MODEL deepseek-chat
set_env "$ENTERPRISE_ENV" INGEST_CLEAN_MODEL deepseek-chat
sudo grep -E '^(PLATFORM_KNOWLEDGE_MODEL|LLM_MODEL)=' "$PLATFORM_ENV"
sudo grep -E '^(INGEST_CLEAN_MODEL|LLM_MODEL)=' "$ENTERPRISE_ENV"

echo "### 2. 平台发布"
[ -s "$NEW_JAR" ] || { echo "ERROR: $NEW_JAR 缺失"; exit 1; }
sudo install -m 640 -o aicode -g aicode "$NEW_JAR" /opt/ai-code/app/platform/app.jar.new
sudo bash /tmp/remote-deploy.sh platform

echo "### 3. 重启企业服务（清洗模型生效）"
sudo systemctl restart ai-code-enterprise.service
code=""
for i in $(seq 1 45); do
  code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 3 http://127.0.0.1:8081/api/v1/auth/me || true)
  [ "$code" = "401" ] && break
  sleep 2
done
echo "ent_me_status=$code"

echo "### 4. 终检"
echo "platform_health=$(curl -s -o /dev/null -w '%{http_code}' --max-time 3 http://127.0.0.1:8084/actuator/health)"
journalctl -u ai-code-platform --since '3 min ago' --no-pager | grep -iE "knowledge|ERROR" | tail -5
