#!/usr/bin/env bash
# =============================================================================
# Week 34 云端验收（只读，不改数据）：迁移 V9 / 审计接口 / 新列 / 扫描器日志
# 用法（本机）：powershell -ExecutionPolicy Bypass -File .\remote.ps1 -Script .\deploy\app\cloud-week34-check.sh
# 说明：容器名为 pg16；库名/账号从 enterprise .env 读取，脚本不打印密码与令牌。
# =============================================================================
set -uo pipefail
APP_DIR=/opt/ai-code/app/enterprise
BASE=http://127.0.0.1:8081
PASS=0
FAIL=0
ok() { echo "  PASS $1"; PASS=$((PASS + 1)); }
bad() { echo "  FAIL $1"; FAIL=$((FAIL + 1)); }

TOKEN=$(sudo grep '^ENTERPRISE_ADMIN_TOKEN=' "$APP_DIR/.env" | cut -d= -f2-)

echo "### 1. 运维审计接口（W34 新路由）"
code_no=$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 "$BASE/api/v1/admin/ingest-jobs/audit")
[ "$code_no" = "403" ] && ok "无令牌 403（fail closed）" || bad "无令牌=$code_no"
code=$(curl -s -o /tmp/w34-audit.json -w '%{http_code}' --max-time 5 \
  -H "X-Admin-Token: $TOKEN" "$BASE/api/v1/admin/ingest-jobs/audit?limit=5")
[ "$code" = "200" ] && ok "带令牌 200" || bad "带令牌=$code"
echo -n "  body: "
head -c 240 /tmp/w34-audit.json 2>/dev/null
echo

echo "### 2. 迁移版本（真实 PostgreSQL）"
echo "  jar_time=$(stat -c '%y' "$APP_DIR/app.jar")"
journalctl -u ai-code-enterprise --since '30 min ago' --no-pager \
  | grep -E 'now at version v9' | tail -1 | sed 's/^.*: //'

echo "### 3. 库表结构"
DB_URL=$(sudo grep '^SPRING_DATASOURCE_URL=' "$APP_DIR/.env" | cut -d= -f2-)
DB_USER=$(sudo grep '^SPRING_DATASOURCE_USERNAME=' "$APP_DIR/.env" | cut -d= -f2-)
DB_PASS=$(sudo grep '^SPRING_DATASOURCE_PASSWORD=' "$APP_DIR/.env" | cut -d= -f2-)
DB_NAME=$(echo "$DB_URL" | sed 's#.*/##; s#?.*##')
q() { docker exec -e PGPASSWORD="$DB_PASS" pg16 psql -U "$DB_USER" -d "$DB_NAME" -tAc "$1" 2>/dev/null; }

cols=$(q "SELECT count(*) FROM information_schema.columns WHERE table_name='ingest_job' AND column_name IN ('error_code','retry_count','retry_after_seconds','next_retry_at')")
[ "$cols" = "4" ] && ok "ingest_job 4 个新列齐" || bad "ingest_job 新列=$cols"
tables=$(q "SELECT count(*) FROM information_schema.tables WHERE table_name IN ('ingest_job_batch','ingest_admin_audit')")
[ "$tables" = "2" ] && ok "ingest_job_batch / ingest_admin_audit 已建" || bad "新表=$tables"
ver=$(q "SELECT max(version::int) FROM flyway_schema_history WHERE success")
echo "  flyway_max_version=$ver"
[ "$ver" = "9" ] && ok "Flyway 版本=9" || bad "Flyway 版本=$ver"
nulls=$(q "SELECT count(*) FROM ingest_job WHERE error_code IS NULL OR retry_count IS NULL")
[ "$nulls" = "0" ] && ok "历史行默认值正常（无 NULL）" || bad "历史行 NULL=$nulls"
quota=$(q "SELECT count(*) FROM ingest_job WHERE error_code='QUOTA_EXHAUSTED'")
scheduled=$(q "SELECT count(*) FROM ingest_job WHERE next_retry_at IS NOT NULL")
echo "  quota_jobs=$quota scheduled_retries=$scheduled"

echo "### 4. 扫描器日志（最近 5 分钟）"
journalctl -u ai-code-enterprise --since '5 min ago' --no-pager | grep -E '\[ingest\]' | tail -8

echo "### 5. 页面"
for u in / /ent/knowledge; do
  c=$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 "http://127.0.0.1$u")
  [ "$c" = "200" ] && ok "页面 $u 200" || bad "页面 $u=$c"
done

echo
echo "RESULT PASS=$PASS FAIL=$FAIL"
