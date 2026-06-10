# OOM 排查指南

每个 OOM 场景的排查记录，按真实生产排查流程填写。

---

## 场景1: Java Heap Space (已完成 2026-06-06)

### 基本信息
- **触发端点**: `GET /api/oom/heap`
- **JVM 参数**: `-Xmx128m -Xms128m -XX:+HeapDumpOnOutOfMemoryError`
- **OOM 类型**: `java.lang.OutOfMemoryError: Java heap space`

### 阶段0: 正常运行基线
- 健康检查: UP, 正常
- 正常接口延迟: 3ms
- jstat 基线: OU=5.7MB, FGC=0, YGC=6

### 阶段1: 感知异常
- 正常接口延迟从 3ms 退化到 60ms+ (20倍恶化)
- 这是生产环境中首次感知到的现象: 接口变慢

### 阶段2: 识别症状
- jstat 输出: OU=128MB/129MB (99%!), FGC=5
- GC 日志: Full GC 125M→124M, 只回收了 1MB
- 日志中 OOM 堆栈: `java.lang.OutOfMemoryError: Java heap space`

### 阶段3: 保留现场
- heap dump: ./dumps/heap-oom.hprof (80MB), 自动生成
- 手动 dump: ./dumps/heap-oom-manual.hprof (81MB)

### 阶段4: 深入分析 (jmap/jcmd)
- jmap -histo: `[B` (byte数组) 47,714 实例, 62.6 MB (堆的~50%)
- 这些是 1MB 的 byte 数组, 被静态 ArrayList 持有, GC Root 可达

### 阶段5: 代码溯源
- 根因: `static final List<byte[]> LEAK_CONTAINER` 是 GC Root
- 无限循环 `while(true) LEAK_CONTAINER.add(new byte[1024*1024])` 
- 约 100 次后堆满 128MB
- GC Root 链: HeapOomService.class → LEAK_CONTAINER → Object[] → byte[1MB] × N
- 是典型的内存泄漏: 静态集合无限增长

### 阶段6: 修复与验证
- 修复方案: LRU 淘汰, 限制最大容量 50MB, 超出时 remove(0)
- 验证: 重新用 128MB 堆启动, 分配 200×1MB=200MB 数组, 容器保持 50MB, 未 OOM
- 生产环境更佳做法: Guava Cache / Caffeine / Redis 等有界缓存

---

## 场景2: GC Overhead Limit Exceeded

### 基本信息
- **触发端点**: `GET /api/oom/gc-overhead`
- **JVM 参数**: `-Xmx64m -Xms64m`
- **OOM 类型**: `java.lang.OutOfMemoryError: GC overhead limit exceeded`

(后续阶段同上...)

---

## 场景3: Metaspace
(同上...)

## 场景4: Direct Buffer Memory
(同上...)

## 场景5: Native Thread
(同上...)

## 场景6: Array Size Exceeds VM Limit
(同上...)
