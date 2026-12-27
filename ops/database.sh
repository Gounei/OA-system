#!/usr/bin/env bash
# 备份当前 Compose 项目的业务库。restore-test 仅能写入新建的无网络容器。
set -euo pipefail
umask 077
export LC_ALL=C
cd "$(dirname "$0")/.."

digest() { openssl dgst -sha256 -r | awk '{print $1}'; }
rows() { grep '^INSERT INTO ' | digest; }
dump=(mysqldump --single-transaction --quick --skip-triggers --no-tablespaces
  --skip-add-drop-table --skip-add-locks --skip-disable-keys --set-gtid-purged=OFF
  --hex-blob --default-character-set=utf8mb4 --skip-extended-insert --order-by-primary flowoa)

case "${1:-}" in
  backup)
    directory=${FLOWOA_BACKUP_DIR:-.tools/db-backups}
    mkdir -p "$directory"
    archive=$(mktemp "$directory/flowoa-$(date -u +%Y%m%dT%H%M%SZ).XXXXXXXX")
    trap 'if [[ -f "$archive" ]]; then unlink "$archive"; fi' EXIT
    bash ops/stack.sh exec -T mysql sh -ec '
      export MYSQL_PWD="$MYSQL_PASSWORD"
      tool=$1; shift
      exec "$tool" --user="$MYSQL_USER" "$@"
    ' sh "${dump[@]}" | gzip -c >"$archive"
    gzip -t "$archive"
    digest <"$archive" >"$archive.sql.gz.sha256"
    mv "$archive" "$archive.sql.gz"
    trap - EXIT
    echo "$archive.sql.gz"
    ;;
  restore-test)
    source=${2:?请指定本工具生成的 .sql.gz 文件}
    [[ -s "$source" && -s "$source.sha256" && $(digest <"$source") == "$(cat "$source.sha256")" ]] ||
      { echo '备份缺失或摘要不匹配。' >&2; exit 1; }
    # 不挂载生产卷，任何 SQL（包括 USE）都只能作用于本次演练实例。
    expected=$(gzip -dc <"$source" | rows)
    MYSQL_ROOT_PASSWORD=$(openssl rand -hex 24)
    export MYSQL_ROOT_PASSWORD
    db=$(docker run -d --rm --network none -e MYSQL_ROOT_PASSWORD -e MYSQL_DATABASE=flowoa mysql:8.4)
    unset MYSQL_ROOT_PASSWORD
    # 手动移除仍在运行的容器时，显式回收 MySQL 镜像为数据目录创建的匿名卷。
    trap 'docker rm --force --volumes "$db" >/dev/null' EXIT
    temp_db() {
      docker exec -i "$db" sh -ec '
        export MYSQL_PWD="$MYSQL_ROOT_PASSWORD"
        tool=$1; shift
        exec "$tool" --user=root "$@"
      ' sh "$@"
    }
    for ((i=0; i<90; i++)); do
      # 初始化时的临时进程尚未接管 PID 1，必须等待正式实例就绪。
      if [[ $(docker exec "$db" cat /proc/1/comm) == mysqld ]] &&
         temp_db mysql -Nse 'SELECT 1' flowoa </dev/null >/dev/null 2>&1; then
        break
      fi
      sleep 2
    done
    (( i < 90 )) || { echo '演练实例启动超时。' >&2; exit 1; }
    gzip -dc <"$source" | temp_db mysql --binary-mode=1 --default-character-set=utf8mb4 flowoa
    tables=$(temp_db mysql -Nse 'SHOW TABLES' flowoa </dev/null | sort)
    required=$(awk '/^CREATE TABLE IF NOT EXISTS / {gsub(/\140/, "", $6);print $6}' docs/schema-mysql.sql | sort)
    [[ "$required" == "$tables" ]] || { echo '恢复后的表名与建库脚本不一致。' >&2; exit 1; }
    actual=$(temp_db "${dump[@]}" </dev/null | rows)
    [[ "$expected" == "$actual" ]] || { echo '恢复后逐行导出摘要不匹配。' >&2; exit 1; }
    temp_db mysql -Nse 'SELECT COUNT(*) AS accounts, (SELECT COUNT(*) FROM applications) AS applications, (SELECT COUNT(*) FROM application_files) AS files FROM employees' flowoa </dev/null |
      awk '{print "accounts=" $1 ", applications=" $2 ", files=" $3}'
    echo '隔离恢复通过，表名与逐行导出摘要一致。'
    ;;
  *)
    echo '用法: bash ops/database.sh backup | restore-test <文件.sql.gz>' >&2
    exit 2
    ;;
esac
