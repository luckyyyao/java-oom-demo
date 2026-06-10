#!/bin/bash
# monitor.sh — 模拟生产环境健康检查轮询
# 使用: ./monitor.sh [port]
# 每秒请求 /actuator/health 和 /api/normal，输出状态变化

PORT=${1:-8080}
BASE_URL="http://localhost:${PORT}"

echo "========================================"
echo "  OOM Demo 监控面板 (模拟生产告警系统)"
echo "  目标: ${BASE_URL}"
echo "  轮询: 每秒 1 次"
echo "  按 Ctrl+C 退出"
echo "========================================"
echo ""

PREV_STATUS="UNKNOWN"

while true; do
    TIMESTAMP=$(date '+%H:%M:%S')

    # 健康检查
    HEALTH_OUTPUT=$(curl -s -o /dev/null -w "%{http_code}" --connect-timeout 2 --max-time 3 "${BASE_URL}/actuator/health" 2>&1)
    HEALTH_CODE=$?

    # 正常接口
    NORMAL_OUTPUT=$(curl -s --connect-timeout 2 --max-time 3 "${BASE_URL}/api/normal" 2>&1)
    NORMAL_CODE=$?

    # 判断状态
    if [ "$HEALTH_CODE" -eq 0 ] && [ "$HEALTH_OUTPUT" == "200" ]; then
        CURRENT_STATUS="HEALTHY"
        STATUS_ICON="[OK]"
    elif [ "$HEALTH_CODE" -eq 28 ] || [ "$NORMAL_CODE" -eq 28 ]; then
        CURRENT_STATUS="TIMEOUT"
        STATUS_ICON="[!!] 超时"
    elif [ "$HEALTH_OUTPUT" == "000" ]; then
        CURRENT_STATUS="DOWN"
        STATUS_ICON="[!!] 连接拒绝"
    else
        CURRENT_STATUS="UNHEALTHY"
        STATUS_ICON="[! ] HTTP ${HEALTH_OUTPUT}"
    fi

    # 状态变化时高亮输出
    if [ "$CURRENT_STATUS" != "$PREV_STATUS" ]; then
        echo ""
        echo "=== 状态变化: ${PREV_STATUS} → ${CURRENT_STATUS} ==="
        echo ""
    fi

    # 每秒输出一行
    printf "[%s] %-12s | health: %-6s | normal: %-4s\n" \
        "$TIMESTAMP" "$STATUS_ICON" "$HEALTH_OUTPUT" "$NORMAL_CODE"

    PREV_STATUS="$CURRENT_STATUS"
    sleep 1
done
