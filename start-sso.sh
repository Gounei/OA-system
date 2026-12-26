#!/usr/bin/env bash
# 本地课设演示。三个服务只监听回环地址，退出后清空演示数据。
set -euo pipefail
umask 077
cd "$(dirname "$0")"
root=$(pwd -P)
# 仓库可能位于云同步目录。将临时数据库、PID 和构建产物放在仓库之外，各工作副本相互隔离。
project=$(printf '%s' "$root" | cksum | awk '{print $1}')
cache="$HOME/.cache/flowoa-sso/$project"
run="$cache/run"
logs="$root/logs/sso"
version=26.8.4
digest=4e9aad1a4beed29335f2b4e0880cbf63409c9e87ec99ae2de89a44870e88b1d0
archive="$cache/keycloak-$version.zip"
kc="$cache/keycloak-$version"
export SSO_OA_PORT=${SSO_OA_PORT:-18090} SSO_PORTAL_PORT=${SSO_PORTAL_PORT:-18092} SSO_IDP_PORT=${SSO_IDP_PORT:-18080}
oa="http://127.0.0.1:$SSO_OA_PORT"
issuer="http://127.0.0.1:$SSO_IDP_PORT/realms/flowoa"

fail() { echo "启动失败：$*" >&2; exit 1; }
running() {
    [[ -f "$run/launcher.pid" ]] || return 1
    read -r launcher < "$run/launcher.pid" || return 1
    [[ "$launcher" =~ ^[1-9][0-9]*$ ]] && ps -p "$launcher" -o command= | grep -q 'start-sso\.sh'
}
if [[ ${1:-} == stop ]]; then
    if running; then
        kill -TERM "$launcher"
        for i in {1..60}; do [[ -e "$run/launcher.pid" ]] || break; sleep 0.5; done
        [[ ! -e "$run/launcher.pid" ]] || fail "进程仍在停止，请查看 $logs"
        echo "SSO 演示已停止。"
    else
        echo "当前没有运行中的 SSO 演示。"
    fi
    exit
fi
[[ $# == 0 ]] || fail "用法：./start-sso.sh [stop]"
if running; then
    if [[ -s "$run/url" ]]; then
        echo "演示已在运行。$(cat "$run/url")"
        if [[ ${SSO_OPEN_BROWSER:-0} == 1 ]]; then open "$(cat "$run/url")" || true; fi
    else
        echo "演示正在启动，请等待原终端显示登录地址。"
    fi
    exit
fi
if [[ -x /usr/libexec/java_home ]] && jdk=$(/usr/libexec/java_home -F -v 21 2>/dev/null); then
    export JAVA_HOME="$jdk"
    export PATH="$JAVA_HOME/bin:$PATH"
fi
for tool in java javac curl unzip openssl; do
    command -v "$tool" >/dev/null || fail "需要安装 $tool"
done
java_version=$(java -XshowSettings:properties -version 2>&1 | awk '/java.specification.version =/ {print $3}')
[[ "$java_version" == 21 || "$java_version" == 25 ]] || fail "推荐使用 JDK 21 启动本项目。"
for port in "$SSO_OA_PORT" "$SSO_IDP_PORT" "$SSO_PORTAL_PORT"; do
    [[ "$port" =~ ^[1-9][0-9]{3,4}$ ]] && (( port <= 65535 && port >= 1024 )) || fail "端口无效：$port"
    if (echo >/dev/tcp/127.0.0.1/"$port") 2>/dev/null; then
        fail "本地端口 $port 已占用。可通过 SSO_OA_PORT、SSO_IDP_PORT、SSO_PORTAL_PORT 修改端口。"
    fi
done
[[ $SSO_OA_PORT != "$SSO_IDP_PORT" && $SSO_OA_PORT != "$SSO_PORTAL_PORT" && $SSO_IDP_PORT != "$SSO_PORTAL_PORT" ]] || fail "三个端口需要各不相同。"

mkdir -p "$logs" "$cache"
if [[ -d "$run" ]]; then
    mv "$run" "$cache/previous-$$"
fi
mkdir "$run" || fail "已有另一个进程在启动，请稍后再试。"
echo $$ > "$run/launcher.pid"
cleanup() {
    trap - INT TERM HUP EXIT
    for pid in ${portal_pid:-} ${oa_pid:-} ${idp_pid:-}; do kill -TERM "$pid" 2>/dev/null || true; done
    for pid in ${portal_pid:-} ${oa_pid:-} ${idp_pid:-}; do wait "$pid" 2>/dev/null || true; done
    rm -f "$archive.$$.part"
    rm -rf "$run"
}
trap cleanup EXIT
trap 'exit 0' INT TERM HUP

echo "[1/4] 准备 Keycloak $version"
if [[ ! -s "$archive" ]]; then
    curl -fL --retry 3 --connect-timeout 15 --progress-bar \
        "https://repo.maven.apache.org/maven2/org/keycloak/keycloak-quarkus-dist/$version/keycloak-quarkus-dist-$version.zip" \
        -o "$archive.$$.part" || fail "首次启动需要联网下载 Keycloak"
    mv "$archive.$$.part" "$archive"
fi
actual=$(openssl dgst -sha256 "$archive" | awk '{print $NF}')
[[ "$actual" == "$digest" ]] || fail "Keycloak 文件校验未通过，请删除 $archive 后重试。"
if [[ ! -f "$kc/bin/kc.sh" ]]; then
    unzip -qo "$archive" -d "$cache"
fi

echo "[2/4] 构建 FlowOA 与员工服务门户"
build() {
    local pom=$1 output=$2
    local maven=(bash "$root/mvnw")
    if command -v mvn >/dev/null; then maven=(mvn); fi
    # 优先使用已缓存依赖，首次构建或有新依赖时再联网。
    "${maven[@]}" -B -o -f "$pom" -Dflowoa.build.directory="$run/$output" -Dmaven.test.skip=true package >>"$logs/build.log" 2>&1 ||
        "${maven[@]}" -B -f "$pom" -Dflowoa.build.directory="$run/$output" -Dmaven.test.skip=true package >>"$logs/build.log" 2>&1 ||
        fail "Maven 构建失败，请查看 $logs/build.log"
}
: > "$logs/build.log"
build pom.xml build-oa
build sso/portal/pom.xml build-portal
mv "$run/build-oa/flowoa-1.0.0.jar" "$run/oa.jar"
mv "$run/build-portal/flow-portal.jar" "$run/portal.jar"

ready() {
    local service=$1 pid=$2 url=$3
    for i in {1..180}; do
        kill -0 "$pid" 2>/dev/null || fail "$service 进程退出，请查看 $logs/$service.log"
        if curl --noproxy '*' -fs --max-time 2 "$url" -o /dev/null; then return; fi
        sleep 1
    done
    fail "$service 启动超时，请查看 $logs/$service.log"
}

echo "[3/4] 初始化统一身份认证和演示账号"
mkdir -p "$kc/data/import" "$kc/themes/flowoa/login/resources/img"
cp -R "$root/sso/theme/flowoa/." "$kc/themes/flowoa/"
cp "$root/src/main/resources/static/favicon.svg" "$root/src/main/resources/static/img/skyline.webp" \
    "$kc/themes/flowoa/login/resources/img/"
cp "$root/sso/flowoa-realm.json" "$kc/data/import/"
oa_secret=$(openssl rand -hex 32)
portal_secret=$(openssl rand -hex 32)
cd "$run"
# 不继承普通 OA 的数据库和服务器配置。运行目录为空，所有演示配置来自 jar。
unset SPRING_APPLICATION_JSON SPRING_CONFIG_LOCATION SPRING_CONFIG_ADDITIONAL_LOCATION SPRING_CONFIG_IMPORT \
    SPRING_PROFILES_ACTIVE SPRING_PROFILES_INCLUDE SPRING_DATASOURCE_URL SPRING_DATASOURCE_DRIVER_CLASS_NAME \
    SPRING_DATASOURCE_USERNAME SPRING_DATASOURCE_PASSWORD SPRING_CACHE_TYPE SERVER_SERVLET_CONTEXT_PATH \
    SERVER_SERVLET_SESSION_COOKIE_NAME SERVER_SSL_ENABLED
# 仅使用本机地址，避免离线演示时认证中心等待外部 DNS。
SSO_OA_SECRET="$oa_secret" SSO_PORTAL_SECRET="$portal_secret" \
    KC_BOOTSTRAP_ADMIN_USERNAME=bootstrap KC_BOOTSTRAP_ADMIN_PASSWORD="$(openssl rand -hex 32)" \
    JAVA_OPTS_APPEND="-Djdk.net.hosts.file=/etc/hosts" \
    bash "$kc/bin/kc.sh" start-dev --db=dev-mem --http-host=127.0.0.1 --http-port="$SSO_IDP_PORT" \
    --hostname="http://127.0.0.1:$SSO_IDP_PORT" --import-realm >"$logs/keycloak.log" 2>&1 &
idp_pid=$!
ready keycloak "$idp_pid" "$issuer/.well-known/openid-configuration"

echo "[4/4] 启动两个独立应用"
SSO_OA_SECRET="$oa_secret" java -jar oa.jar --spring.profiles.active=demo,sso \
    --server.address=127.0.0.1 --server.port="$SSO_OA_PORT" >"$logs/oa.log" 2>&1 &
oa_pid=$!
SSO_PORTAL_SECRET="$portal_secret" java -jar portal.jar \
    --server.address=127.0.0.1 --server.port="$SSO_PORTAL_PORT" >"$logs/portal.log" 2>&1 &
portal_pid=$!
ready oa "$oa_pid" "$oa/login"
ready portal "$portal_pid" "http://127.0.0.1:$SSO_PORTAL_PORT/portal.css"
echo "$oa/login" > "$run/url"
echo "FlowOA 登录页   $oa/login"
echo "员工服务门户    http://localhost:$SSO_PORTAL_PORT/"
echo "点击「统一身份认证」，使用 zhangwei / 123456 登录，从工作台打开员工服务门户。"
echo "按 Ctrl+C 或在另一终端运行 ./start-sso.sh stop 停止本次演示。"
if [[ ${SSO_OPEN_BROWSER:-0} == 1 ]]; then open "$oa/login" || true; fi
while kill -0 "$oa_pid" && kill -0 "$portal_pid" && kill -0 "$idp_pid"; do sleep 1; done
fail "有服务意外停止，请查看 $logs"
