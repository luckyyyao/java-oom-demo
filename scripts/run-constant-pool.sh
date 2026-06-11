#!/bin/bash
# 场景8: Runtime Constant Pool OOM
# 通过 String.intern() 不断向运行时常量池添加字符串。
#
# JDK 版本差异：
# - JDK 1.6: 常量池在 PermGen，会报 PermGen space OOM
# - JDK 1.7+: 常量池移到堆中，限制 PermSize 不再生效
#   此场景主要用于观察"去永久代"对程序行为的影响

export JAVA_HOME=${JAVA_HOME:-/Library/Java/JavaVirtualMachines/jdk-11.jdk/Contents/Home}
JAVA="${JAVA_HOME}/bin/java"

mkdir -p ../dumps ../logs

# 场景标识（用于应用日志分文件）
export SCENARIO=constant-pool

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

echo ""

# JDK 1.6 使用 PermSize 限制常量池
# JDK 11 中常量池在堆中，通过限制堆大小来观察行为
JVM_ARGS="-Xmx128m -Xms128m \
  -XX:+HeapDumpOnOutOfMemoryError \
  -XX:HeapDumpPath=../dumps/constant-pool.hprof \
  -Xlog:gc*:file=../logs/gc-${SCENARIO}.log:time,level,tags:filecount=5,filesize=10M \
  -XX:+PrintCommandLineFlags"

echo "=== 场景8: Runtime Constant Pool OOM ==="
echo "JVM 参数: ${JVM_ARGS}"
echo "堆大小: 128MB"
echo "触发端点: GET /api/oom/constant-pool"
echo "JDK 版本差异:"
echo "  - JDK 1.6: 常量池在 PermGen，会报 PermGen space"
echo "  - JDK 1.7+: 常量池在堆中，此场景观察'去永久代'的影响"
echo ""

cd "$(dirname "$0")/.." || exit 1
${JAVA} ${JVM_ARGS} -jar target/java-oom-demo-1.0.0.jar