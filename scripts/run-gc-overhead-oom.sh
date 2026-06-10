#!/bin/bash
# 场景2: GC Overhead Limit Exceeded
# 极小堆 (64MB) + 高速对象分配 = GC 不堪重负

export JAVA_HOME=${JAVA_HOME:-/Library/Java/JavaVirtualMachines/jdk-11.jdk/Contents/Home}
JAVA="${JAVA_HOME}/bin/java"

mkdir -p ../dumps ../logs

# 场景标识（用于应用日志分文件）
export SCENARIO=gc-overhead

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

JVM_ARGS="-Xmx64m -Xms64m \
  -XX:+HeapDumpOnOutOfMemoryError \
  -XX:HeapDumpPath=../dumps/gc-overhead-oom.hprof \
  -Xlog:gc*:file=../logs/gc-gc-overhead.log:time,level,tags:filecount=5,filesize=10M \
  -XX:+PrintCommandLineFlags \
  -XX:+UseGCOverheadLimit"

echo "=== 场景2: GC Overhead Limit Exceeded ==="
echo "JVM 参数: ${JVM_ARGS}"
echo "堆大小: 64MB (极小)"
echo "触发端点: GET /api/oom/gc-overhead"
echo "提示: jstat -gc <pid> 1s 观察 FGC 飙升"
echo ""

cd "$(dirname "$0")/.." || exit 1
${JAVA} ${JVM_ARGS} -jar target/java-oom-demo-1.0.0.jar
