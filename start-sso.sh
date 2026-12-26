#!/usr/bin/env bash
# 兼容原来的双击入口。与 IDE 一样只启动 OA，认证服务由 Spring 管理。
set -euo pipefail
cd "$(dirname "$0")"
pidfile=logs/oa-shortcut.pid
port=${SERVER_PORT:-8090}
base="http://127.0.0.1:$port"

if [[ ${1:-} == stop ]]; then
    if [[ -f "$pidfile" ]] && read -r pid < "$pidfile" && [[ "$pid" =~ ^[1-9][0-9]*$ ]] &&
            ps -p "$pid" -o command= | grep -q 'start-sso\.sh'; then
        kill -TERM "$pid"
    else
        echo "没有通过快捷方式启动的项目。其他实例请在原终端或 IDE 中停止。"
    fi
    exit 0
fi
[[ $# == 0 && "$port" =~ ^[1-9][0-9]{0,4}$ ]] && (( port <= 65535 )) || exit 1

ready() {
    curl --noproxy '*' --max-time 2 -fs "$base/login/sso-status" | grep -q '"state"'
}
open_login() {
    echo "FlowOA 登录页  $base/login"
    if [[ ${SSO_OPEN_BROWSER:-0} == 1 ]]; then open "$base/login" || true; fi
}
if ready; then
    open_login
    exit 0
fi

if [[ -x /usr/libexec/java_home ]] && jdk=$(/usr/libexec/java_home -F -v 21 2>/dev/null); then
    export JAVA_HOME="$jdk" PATH="$jdk/bin:$PATH"
fi
mkdir -p logs
echo $$ > "$pidfile"
sh ./mvnw spring-boot:run &
app=$!
stop() {
    kill -TERM "$app" 2>/dev/null || true
    wait "$app" || true
    exit 0
}
trap stop INT TERM HUP
trap 'if [[ "$(cat "$pidfile" 2>/dev/null)" == "$$" ]]; then unlink "$pidfile"; fi' EXIT
while kill -0 "$app" 2>/dev/null; do
    if ready; then open_login; break; fi
    sleep 1
done
wait "$app"
