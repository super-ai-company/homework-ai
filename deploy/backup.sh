#!/bin/bash
# 在服务器上备份数据库：backup.sh [名字]。每天 cron 调一次，保留 14 份。照片随作业 180 天自动删，不另备份。
set -euo pipefail
B=/srv/backups/homework; mkdir -p "$B"; F="$B/${1:-daily-$(date +%F)}.sql.gz"
docker exec m4-homework-mysql sh -c 'MYSQL_PWD=$(cat /run/pw) exec mysqldump -uhomework --single-transaction --no-tablespaces homework' | gzip > "$F.tmp"
gzip -t "$F.tmp"; [ "$(gunzip -c "$F.tmp" | tail -1 | grep -c 'Dump completed')" = 1 ]; mv "$F.tmp" "$F"; chmod 600 "$F"
find "$B" -name 'daily-*.sql.gz' -mtime +14 -delete
