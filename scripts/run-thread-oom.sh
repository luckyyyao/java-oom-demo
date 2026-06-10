#!/bin/bash
# 场景5: Unable to Create New Native Thread
# 线程数超过操作系统限制
#
# Linux 生产环境排查重点:
#   ulimit -u                 — 当前用户最大进程/线程数
#   cat /proc/sys/kernel/threads-max  — 系统全局线程上限
#   /etc/security/limits.conf — nproc 配置
#
# macOS 本地注意:
#   线程限制机制与 Linux 有差异, 体验可能不完全一致
#   用 ulimit -u 和 sysctl kern.num_taskthreads 查看限制

export JAVA_HOME=${JAVA_HOME:-/Library/Java/JavaVirtualMachines/jdk-11.jdk/Contents/Home}
JAVA="${JAVA_HOME}/bin/java"

mkdir -p ../dumps ../logs

# 场景标识（用于应用日志分文件）
export SCENARIO=thread

# ========================================
# 日志归档：避免多次运行覆盖旧日志
# ========================================
TIMESTAMP=$(date +%Y%m%d-%H%M%S)
mkdir -p ../logs/archive ../dumps/archive

# 备份该场景的已有应用日志
if [ -f "../logs/${SCENARIO}.log" ]; then
    mv "../logs/${SCENARIO}.log" "../logs/archive/${SCENARIO}-${TIMESTAMP}.log"
    echo "[归档] 应用日志 → logs/archive/${SCENARIO}-${TIMESTAMP}.log"
fi

# 备份已有 GC 日志（包括滚动历史文件）
for f in ../logs/gc-${SCENARIO}.log ../logs/gc-${SCENARIO}.log.*; do
    [ -e "$f" ] || continue
    b=$(basename "$f")
    mv "$f" "../logs/archive/${b%.log}-${TIMESTAMP}.log"
    echo "[归档] GC 日志 → logs/archive/${b%.log}-${TIMESTAMP}.log"
done

# 备份已有 Heap Dump
for f in ../dumps/*${SCENARIO}*.hprof; do
    [ -e "$f" ] || continue
    b=$(basename "$f")
    mv "$f" "../dumps/archive/${b%.hprof}-${TIMESTAMP}.hprof"
    echo "[归档] Heap Dump → dumps/archive/${b%.hprof}-${TIMESTAMP}.hprof"
done
echo ""

# Linux 上每个线程默认栈大小 1MB, 可用 -Xss 调整
# 此处设小栈以创建更多线程
JVM_ARGS="-Xmx256m -Xms256m \
  -Xss256k \
  -XX:+HeapDumpOnOutOfMemoryError \
  -XX:HeapDumpPath=../dumps/thread-oom.hprof \
  -Xlog:gc*:file=../logs/gc-thread.log:time,level,tags:filecount=5,filesize=10M \
  -XX:+PrintCommandLineFlags"

echo "=== 场景5: Native Thread OOM ==="
echo "JVM 参数: ${JVM_ARGS}"
echo "线程栈大小: 256KB (-Xss256k)"
echo "触发端点: GET /api/oom/thread"
echo ""
echo "!!! 警告: 此场景可能导致系统卡死 !!!"
echo "Linux 排查: ulimit -u, cat /proc/sys/kernel/threads-max"
echo "macOS 排查: ulimit -u, sysctl kern.num_taskthreads"
echo ""
ulimit -u
echo "当前 ulimit -u (最大进程/线程数): $(ulimit -u)"
echo ""

cd "$(dirname "$0")/.." || exit 1
${JAVA} ${JVM_ARGS} -jar target/java-oom-demo-1.0.0.jar
