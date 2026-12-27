#!/usr/bin/env bash
# 仅供隔离的 Compose 核心服务使用。相对路径以仓库根目录为准。
set -euo pipefail
umask 077
cd "$(dirname "$0")/.."
config=${FLOWOA_ENV_FILE:-.tools/compose.env}
if [[ ${1:-} == init ]]; then
  mkdir -p "$(dirname "$config")"
  # 先生成完整内容，再以 noclobber 创建，避免覆盖已有卷使用的凭据。
  values=
  for key in MYSQL_ROOT_PASSWORD MYSQL_PASSWORD REDIS_PASSWORD BOOTSTRAP_PASSWORD; do
    value=$(openssl rand -hex 24)
    values+="FLOWOA_${key}=${value}"$'\n'
  done
  (set -C; printf '%s' "$values" > "$config")
  echo "已在 $config 生成连接配置，请妥善保管。"
  exit
fi
[[ -f "$config" ]] || { echo '请先运行 bash ops/stack.sh init。' >&2; exit 1; }
monitor="${config}.monitor"
if [[ ${1:-} == init-monitor ]]; then
  token=$(openssl rand -hex 32)
  password=$(openssl rand -hex 24)
  (set -C; printf 'FLOWOA_METRICS_TOKEN=%s\nFLOWOA_GRAFANA_PASSWORD=%s\n' "$token" "$password" > "$monitor")
  echo "已在 $monitor 生成独立监控凭据。"
  exit
fi
args=(--env-file "$config" -f compose.yaml)
if [[ ${FLOWOA_MONITOR:-0} == 1 ]]; then
  [[ -f "$monitor" ]] || { echo '请先运行 bash ops/stack.sh init-monitor。' >&2; exit 1; }
  args+=(--env-file "$monitor" -f compose.monitoring.yaml)
fi
exec docker compose "${args[@]}" "$@"
