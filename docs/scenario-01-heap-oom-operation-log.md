# 场景1: Java Heap Space OOM — 完整排查操作日志

> 日期: 2026-06-06  
> 环境: macOS + JDK 11 + Spring Boot 2.7.18  
> 教学视角: 模拟 Linux 生产环境排查流程

---

## 阶段0：正常运行（建立基线）

### 0.1 启动应用

```bash
# 切换到项目目录
cd /Users/yzq/code/claude-projects/java-oom-demo

# 使用 JDK 11 启动，堆大小 128MB，启用 OOM 自动 heap dump
JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-11.jdk/Contents/Home
mkdir -p dumps logs
$JAVA_HOME/bin/java \
  -Xmx128m -Xms128m \
  -XX:+HeapDumpOnOutOfMemoryError \
  -XX:HeapDumpPath=./dumps/heap-oom.hprof \
  '-Xlog:gc*:file=./logs/gc-heap.log:time,level,tags:filecount=5,filesize=10M' \
  -jar target/java-oom-demo-1.0.0.jar > /tmp/oom-heap-app.log 2>&1 &
```

**输出:**
```
PID: 26459
```

**启动日志 (最后几行):**
```
2026-06-06 21:02:54.231  INFO 26459 --- [main] com.oom.demo.OomDemoApplication :
  Started OomDemoApplication v1.0.0 using Java 11.0.25
  Tomcat started on port(s): 8080 (http) with context path ''
  Started OomDemoApplication in 2.958 seconds (JVM running for 3.512)
```

### 0.2 确认健康状态

```bash
# 健康检查
curl -s http://localhost:8080/actuator/health
```

**输出:**
```json
{
    "status": "UP",
    "components": {
        "diskSpace": {"status": "UP", ...},
        "ping": {"status": "UP"}
    }
}
```
> `status: "UP"` — 服务健康，一切正常。

### 0.3 测试正常接口响应时间

```bash
for i in 1 2 3; do
  curl -s -o /dev/null -w "第${i}次: HTTP %{http_code}, 耗时 %{time_total}s\n" \
    http://localhost:8080/api/normal
done
```

**输出:**
```
第1次: HTTP 200, 耗时 0.003484s
第2次: HTTP 200, 耗时 0.003380s
第3次: HTTP 200, 耗时 0.003465s
```
> 正常延迟约 **3ms**，这是基线。

### 0.4 建立 GC 基线

```bash
jps -l | grep oom          # 先确认 PID
jstat -gc 26459 1 1         # 查看 GC 状态
```

**输出:**
```
S0C    S1C    S0U    S1U      EC       EU        OC         OU       MC     MU    CCSC   CCSU   YGC  YGCT  FGC FGCT  GCT
 0.0  9216.0   0.0  8669.3  72704.0  10240.0   49152.0    5781.0  43056.0 41606.8 5504.0 4937.5    6  0.046   0  0.000 0.046
```

**jstat 列含义:**
| 列 | 含义 | 当前值 | 解读 |
|----|------|--------|------|
| EC/EU | Eden 容量/使用 | 72MB / 10MB | 年轻代正常 |
| OC/OU | Old 容量/使用 | 49MB / 5.7MB | 老年代基本空 |
| MC/MU | Metaspace 容量/使用 | 43MB / 41MB | 正常 |
| YGC | Young GC 次数 | 6 | 启动期间的 GC |
| FGC | Full GC 次数 | **0** | 无 Full GC，健康 |
| GCT | GC 总耗时 | 0.046s | 很短 |

> **基线总结: Old 代仅用 5.7MB，FGC=0。服务健康，性能正常。**

---

## 阶段1：感知异常——怎么知道出问题了？

### 1.1 触发 OOM

```bash
# 后台请求 OOM 触发端点（会运行一段时间直到 OOM）
curl -s --max-time 120 http://localhost:8080/api/oom/heap > /tmp/oom-heap-result.txt 2>&1 &
```

后台触发后，等待约 2 秒让内存开始增长。

### 1.2 观察正常接口退化

```bash
# 反复请求 /api/normal，观察响应变化
for i in $(seq 1 5); do
  curl -s -o /dev/null -w "第${i}次: HTTP %{http_code}, 耗时 %{time_total}s\n" \
    --connect-timeout 2 --max-time 3 http://localhost:8080/api/normal
  sleep 1
done
```

**输出 (OOM 过程中):**
```
第1次: HTTP 200, 耗时 0.064s    ← 从 3ms 恶化到 64ms!
第2次: HTTP 200, 耗时 0.064s
第3次: HTTP 200, 耗时 0.057s
第4次: HTTP 200, 耗时 0.063s
第5次: HTTP 200, 耗时 0.062s
```

> **现象**: 正常接口延迟从 **3ms 飙升到 60ms+，恶化约 20 倍！**  
> 这就是生产环境中你会先感知到的：监控告警 "接口响应时间过长" 或 "P99 延迟飙升"。

### 1.3 阶段1小结

| 观察到 | 判断 |
|--------|------|
| `/api/normal` 延迟从 3ms → 60ms+ | 服务出现严重性能退化 |
| 健康检查仍返回 200 (短暂) | 服务尚未宕机，但已在临界状态 |
| 控制台开始出现大量 GC 日志 | GC 正在疯狂运行 |

**下一步**: 需要登入服务器，用 JDK 工具进一步诊断。

---

## 阶段2：识别症状——什么类型的 OOM？

### 2.1 jstat 实时监控 GC

```bash
jstat -gc 26459 1s 3    # 每秒输出一次，共 3 次
```

**输出 (OOM 临界状态):**
```
S0C  S1C  S0U  S1U     EC     EU        OC         OU       MC     MU   CCSC   CCSU  YGC  YGCT  FGC  FGCT   GCT
 0.0  0.0   0.0  0.0  2048.0   0.0  129024.0  128095.4  44592.0 43075.5 5760.0 5094.5   12  0.068    5  0.103  0.171
 0.0  0.0   0.0  0.0  2048.0   0.0  129024.0  128095.4  44592.0 43075.5 5760.0 5094.5   12  0.068    5  0.103  0.171
 0.0  0.0   0.0  0.0  2048.0   0.0  129024.0  128095.4  44592.0 43075.5 5760.0 5094.5   12  0.068    5  0.103  0.171
```

**关键发现:**

| 指标 | 基线值 | 当前值 | 变化 |
|------|--------|--------|------|
| OU (Old 使用) | 5.7 MB | **128 MB / 129 MB** | 99% 满！ |
| FGC (Full GC 次数) | 0 | **5 次** | 发生了 5 次 Full GC |
| FGCT (Full GC 耗时) | 0 | **0.103s** | Full GC 耗时 |
| EC (Eden 容量) | 72 MB | **2 MB** | JVM 把几乎所有内存分给 Old 代 |

> **OU = 128MB/129MB (99%), FGC = 5**  
> Old 代几乎打满，Full GC 无法回收！

### 2.2 确认 OOM 错误类型

```bash
grep -i "OutOfMemoryError\|OOM 发生" /tmp/oom-heap-app.log
```

**输出:**
```
java.lang.OutOfMemoryError: Java heap space
2026-06-06 21:16:04.479 ERROR --- com.oom.demo.service.HeapOomService :
  >>> OOM 发生! 错误类型: java.lang.OutOfMemoryError: Java heap space
2026-06-06 21:16:04.490 ERROR --- o.a.c.c.C.[.[.[/].[dispatcherServlet] :
  Servlet.service() for servlet [dispatcherServlet] threw exception
  [Handler dispatch failed; nested exception is
   java.lang.OutOfMemoryError: Java heap space] with root cause
java.lang.OutOfMemoryError: Java heap space
```

> **OOM 类型确认: `java.lang.OutOfMemoryError: Java heap space`**  
> 这是堆空间溢出——Java 堆中的对象无法被 GC 回收，新对象分配失败。

### 2.3 GC 日志分析

```bash
tail -10 ./logs/gc-heap.log
```

**关键一行:**
```
GC(24) Pause Full (Heap Inspection Initiated GC) 125M→124M(128M) 20.949ms
```
> Full GC 扫描后: 125MB → 124MB，1 秒内只回收了 **1MB**。  
> GC 日志中 `Humongous regions: 114` — 114 个大对象（每个 > 50% G1 Region 大小）。

### 2.4 阶段2小结

| 观察到的现象 | 说明什么问题 |
|-------------|-------------|
| OU = 128MB / 129MB (99%) | Old 代已满，无可用空间 |
| FGC = 5 次 | Full GC 被频繁触发，但无效 |
| `125M→124M(128M)` | Full GC 几乎回收不到内存 |
| `Java heap space` | 确认是堆空间 OOM |
| 接口返回 HTTP 500 | 请求处理失败 |

**OOM 类型判定**: Java Heap Space — 堆中对象填满，GC 无法回收。

下一步需要导出 heap dump 进行离线分析。

---

## 阶段3：保留现场——抓取分析材料

### 3.1 确认自动 dump

```bash
ls -lh ./dumps/heap-oom.hprof
```

**输出:**
```
-rw-------@ 1 yzq  staff    80M  6  6 21:16 ./dumps/heap-oom.hprof
```
> `-XX:+HeapDumpOnOutOfMemoryError` 参数在 OOM 时自动生成了 80MB 的 heap dump。

### 3.2 手动导出 heap dump (补充)

> 生产环境中 OOM 可能未配置自动 dump，需要手动导出

```bash
jmap -dump:live,format=b,file=./dumps/heap-oom-manual.hprof 26459
```

**输出:**
```
Dumping heap to ./dumps/heap-oom-manual.hprof ...
Heap dump file created
-rw-------@ 1 yzq  staff    81M  6  6 21:18 ./dumps/heap-oom-manual.hprof
```

**命令说明:**
- `-dump:live` — 只 dump 存活对象（先触发一次 Full GC）
- `format=b` — 二进制格式（MAT/jhat 可读）
- `file=xxx.hprof` — 输出文件路径

**Linux 生产环境额外操作 (本环境为 macOS，仅作说明):**
```bash
# Linux: 进程内存映射详情
pmap -x <pid> > pmap.txt           # macOS 替代: vmmap <pid>
# Linux: 线程栈
jstack <pid> > thread.txt
# Linux: 系统内存状态
free -m > mem-before.txt
cat /proc/<pid>/status | grep -E "VmRSS|VmSize|Threads" > proc-status.txt
```

### 3.3 阶段3小结

| 操作 | 产出 | 用途 |
|------|------|------|
| 自动 dump | `./dumps/heap-oom.hprof` (80MB) | OOM 自动生成 |
| 手动 dump | `./dumps/heap-oom-manual.hprof` (81MB) | 手动补充 |
| GC 日志 | `./logs/gc-heap.log` | Full GC 详情 |

---

## 阶段4：深入分析——定位根因

### 4.1 jmap -histo 快速定位

> 在打开 MAT 之前，先用 jmap 查看类直方图——这是最快的排查手段

```bash
jmap -histo:live 26459 | head -35
```

**输出 (关键部分):**
```
 num     #instances         #bytes  class name
-------------------------------------------------------
   1:         47714       62610680  [B                          ← byte数组!
   2:         45175        1084200  java.lang.String
   3:          8164         965520  java.lang.Class
   4:         28299         905568  java.util.concurrent.ConcurrentHashMap$Node
   5:          8234         431512  [Ljava.lang.Object;
   ...
  17:          3062          73488  java.util.ArrayList
```

**分析:**

| 排名 | 类 | 实例数 | 总字节 | 占比 |
|------|-----|--------|--------|------|
| #1 | `[B` (byte数组) | 47,714 | **62.6 MB** | ~50% |
| #2 | `String` | 45,175 | 1.0 MB | ~1% |
| #17 | `ArrayList` | 3,062 | 73 KB | <0.1% |

> **`[B` (byte数组) 占了 62.6 MB，接近堆的 50%！**  
> 这些就是 `new byte[1024 * 1024]` 产生的 1MB 数组。  
> 平均每个数组: 62,610,680 / 47,714 ≈ 1.3KB — 但 top 对象由少量大数组（我们的 1MB 泄漏对象）和大量 Spring 内部小数组组成。

### 4.2 jcmd 类直方图 (另一种方式)

```bash
jcmd 26459 GC.class_histogram | head -20
```
输出与 jmap -histo 一致。

### 4.3 阶段4小结

| 分析手段 | 关键发现 |
|----------|---------|
| jmap -histo | `[B` 62.6MB，堆的 ~50% |
| GC 日志 | Full GC 125M→124M，只回收 1MB |
| 结合代码 | `new byte[1024*1024]` 在静态 List 中 |

**定位到元凶**: byte 数组（`[B`）堆满了堆内存。

---

## 阶段5：代码溯源——为什么会出现这个问题？


### 5.1 查看问题代码

```java
// 文件: src/main/java/com/oom/demo/service/HeapOomService.java

@Service
public class HeapOomService {

  private static final List<byte[]> LEAK_CONTAINER = new ArrayList<>();  // ← GC Root!

  public void trigger() {
    while (true) {
      LEAK_CONTAINER.add(new byte[1024 * 1024]); // 每次 1MB
    }
  }
}
```

### 5.2 static 变量的内存位置

**静态变量 `LEAK_CONTAINER` 的内存结构:**

| 组件 | 存储位置 | 说明 |
|------|---------|------|
| `LEAK_CONTAINER` 变量本身 | **方法区 (Metaspace)** | static 变量的引用地址存在 Metaspace |
| `ArrayList` 对象 | **堆 (Heap)** | `new ArrayList<>()` 创建的对象 |
| `elementData[]` 数组 | **堆 (Heap)** | ArrayList 内部的 Object[] 数组 |
| `byte[1024*1024]` 数组 | **堆 (Heap)** | 每次添加的 1MB 字节数组 |

### 5.3 GC Root 引用链详解

```
Metaspace (方法区)
└── HeapOomService.class 的静态变量表
    └── LEAK_CONTAINER ──┐
               │
               ↓ 强引用
            Heap (堆)
            ┌─────────────────┐
            │ ArrayList 对象  │
            │ ├─ size: 100    │
            │ └─ elementData: │
            │    [Object[]]   │
            └────────┬────────┘
                 │
                 ↓ 强引用
            ┌─────────────────┐
            │ Object[] 数组   │
            │ (ArrayList 容量) │
            └────────┬────────┘
                 │
         ┌─────────────┼─────────────┐
         ↓             ↓             ↓
      byte[1MB]      byte[1MB]    byte[1MB]
      (对象1)        (对象2)      (对象100)
```

> **Metaspace 中的 `LEAK_CONTAINER` 引用 → Heap 中的 ArrayList → Heap 中的 byte 数组**

### 5.4 为什么 GC 无法回收

| 原因 | 说明 |
|------|------|
| **GC Root** | `static` 变量直接存在 Metaspace，是 GC Root，永不被回收 |
| **强引用链** | `LEAK_CONTAINER` → `ArrayList` → `byte[]`，全是强引用 |
| **对象可达性** | GC 标记时从 GC Root 可达 → 标记为 live → 无法清除 |
| **无上限增长** | `while(true)` 不断添加 → ArrayList 动态扩容 → Heap 满 |

### 5.5 生产环境常见类似场景

| 场景 | 问题代码 | 后果 |
|------|---------|------|
| 静态 Map 缓存无上限 | `static Map cache = new HashMap<>();` | 逐渐填满堆 |
| 静态 List 累积数据 | `static List logs = new ArrayList<>();` | OOM |
| 单例 Bean 持有请求级对象 | `@Singleton Bean { List reqData; }` | 请求完成后仍引用 |
| 静态事件监听器 | `static List<Listener> listeners;` | 监听器注册后不清空 |


---

## 阶段6：修复与验证

### 6.1 修复代码

**修复前 (OOM 版本):**
```java
private static final List<byte[]> LEAK_CONTAINER = new ArrayList<>();

public void trigger() {
    while (true) {
        LEAK_CONTAINER.add(new byte[1024 * 1024]); // 无限增长 → OOM
    }
}
```

**修复后 (LRU 淘汰版本):**
```java
private static final List<byte[]> LEAK_CONTAINER =
        Collections.synchronizedList(new ArrayList<>());
private static final int MAX_CAPACITY_MB = 50;

public void trigger() {
    for (int count = 0; count < 200; count++) {
        byte[] chunk = new byte[1024 * 1024];
        synchronized (LEAK_CONTAINER) {
            LEAK_CONTAINER.add(chunk);
            while (LEAK_CONTAINER.size() > MAX_CAPACITY_MB) {
                LEAK_CONTAINER.remove(0);  // LRU: 移除最旧的元素
            }
        }
    }
}
```

**修复原理**: 超出最大容量时移除最旧元素 → 老对象失去强引用 → GC 可回收。

### 6.2 重新编译

```bash
JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-11.jdk/Contents/Home
mvn clean package -DskipTests -q
```

### 6.3 重新启动 (相同 JVM 参数)

```bash
kill 26459 2>/dev/null
$JAVA_HOME/bin/java \
  -Xmx128m -Xms128m \
  -XX:+HeapDumpOnOutOfMemoryError \
  -XX:HeapDumpPath=./dumps/heap-oom.hprof \
  '-Xlog:gc*:file=./logs/gc-heap.log:time,level,tags:filecount=5,filesize=10M' \
  -jar target/java-oom-demo-1.0.0.jar > /tmp/oom-heap-app-v3.log 2>&1 &
```

### 6.4 触发并验证

```bash
curl -s --max-time 30 http://localhost:8080/api/oom/heap
```

**输出:**
```
如果看到这行, OOM 未发生
```

**应用日志:**
```
已分配 20 MB, 当前容器大小: 20 MB
已分配 40 MB, 当前容器大小: 40 MB
已分配 60 MB, 当前容器大小: 50 MB    ← 达到上限，开始 LRU 淘汰
已分配 80 MB, 当前容器大小: 50 MB
已分配 100 MB, 当前容器大小: 50 MB
已分配 120 MB, 当前容器大小: 50 MB
已分配 140 MB, 当前容器大小: 50 MB
已分配 160 MB, 当前容器大小: 50 MB
已分配 180 MB, 当前容器大小: 50 MB
已分配 200 MB, 当前容器大小: 50 MB
完成: 共分配 200 MB, 容器保持 50 MB, 未 OOM
```

> **共分配 200MB 的数组，但容器控制在 50MB，老数据被 GC 回收。验证通过！**

### 6.5 验证 jstat

```bash
jstat -gc <新PID> 1 1
```
OU 应远低于 128MB，FGC 次数不增长。

### 6.6 生产环境修复建议

| 方案 | 适用场景 |
|------|---------|
| 有界缓存 (Caffeine/Guava Cache) | 需要缓存的场景，自动 LRU/LFU 淘汰 |
| LRU LinkedHashMap | Java 内置，简单缓存 |
| 限制集合大小 | 简单场景，手动控制上限 |
| 改用 WeakHashMap | Key 不再被其他地方引用时自动清除 |
| 移到 Redis/外部存储 | 数据量大，不能全放 JVM 堆 |
| 代码 review 检查 static 集合 | 预防：CI 中加入 static 变量检查 |

---

## 附录：排查工具速查表

| 目的 | 命令 | 说明 |
|------|------|------|
| 找 Java 进程 | `jps -l` | 列出所有 Java 进程及主类 |
| GC 实时监控 | `jstat -gc <pid> 1s` | 每秒输出 GC 统计 |
| GC 历史 | `jstat -gc <pid>` | 一次性输出 |
| 类直方图 | `jmap -histo:live <pid>` | Top N 类实例数/字节数 |
| 类直方图 | `jcmd <pid> GC.class_histogram` | 同上 |
| Heap dump | `jmap -dump:live,format=b,file=heap.hprof <pid>` | 导出堆转储 |
| Heap dump (自动) | `-XX:+HeapDumpOnOutOfMemoryError` | OOM 时自动导出 |
| 线程栈 | `jstack <pid> > thread.txt` | 导出所有线程栈 |
| Native 内存 | `jcmd <pid> VM.native_memory summary` | 查看堆外内存 |
| GC 日志 | `-Xlog:gc*:file=./logs/gc.log:...` | JDK 11 GC 日志 |
| MAT 分析 | 用 Eclipse MAT 打开 .hprof | Leak Suspects, Dominator Tree |
| 进程内存 (Linux) | `pmap -x <pid>` 或 `cat /proc/<pid>/status` | OS 层面内存视图 |
| 进程内存 (macOS) | `vmmap <pid>` | macOS 的内存映射工具 |

## 附录：OOM 错误类型速查

| 错误信息 | 内存区域 | 常见原因 |
|---------|---------|---------|
| `Java heap space` | 堆 | 对象泄漏、堆配置太小 |
| `GC overhead limit exceeded` | 堆 | GC 频繁但无效，分配率远大于回收率 |
| `Metaspace` | 元空间 | 动态类加载过多 |
| `Direct buffer memory` | 堆外 | NIO DirectByteBuffer 未释放 |
| `unable to create new native thread` | 系统 | 线程数超 OS 限制 |
| `Requested array size exceeds VM limit` | 堆 | 数组大小超过 JVM 限制 |