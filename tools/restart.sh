#!/bin/bash
# 重编译并重启本机后端，等到健康为止
cd "$(dirname "$0")/.."; pkill -f 'homework-api/target/app.jar' ; pkill -f tools/dev-relay.py; sleep 1
(nohup tools/dev.sh > /tmp/hw-dev.log 2>&1 &); for i in $(seq 300); do sleep 1; curl -sf http://127.0.0.1:19130/actuator/health >/dev/null && { echo up; exit 0; }; pgrep -f tools/dev.sh >/dev/null || break; done; tail -30 /tmp/hw-dev.log; exit 1
