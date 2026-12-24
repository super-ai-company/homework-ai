#!/bin/bash
# 在服务器上备份数据库：backup.sh [名字]。每天 cron 调一次，保留 14 天，发版前的备份也一样（隐私说明里写了 14 天）。照片不备份。
set -euo pipefail
B=/srv/backups/homework; mkdir -p "$B"; chmod 700 "$B"; F="$B/${1:-daily-$(date +%F)}.sql.gz"
docker exec m4-homework-mysql sh -c 'MYSQL_PWD=$(cat /run/pw) exec mysqldump -uhomework --single-transaction --no-tablespaces homework' | gzip > "$F.tmp"
gzip -t "$F.tmp"; [ "$(gunzip -c "$F.tmp" | tail -1 | grep -c 'Dump completed')" = 1 ]; mv "$F.tmp" "$F"; chmod 600 "$F"
find "$B" -maxdepth 1 -name '*.tmp' -mmin +1440 -delete
find "$B" -maxdepth 1 -name '*.sql.gz' -mtime +13 -delete
