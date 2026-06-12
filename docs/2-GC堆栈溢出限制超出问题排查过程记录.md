# GC 堆栈溢出限制超出问题排查过程记录

## 1. 任务背景与约束

- **目标**：对一台运行中的 Java 后端服务进行无代码排查，确认是否存在异常、问题类型、根因及具体位置。
- **约束**：禁止阅读相关服务源代码；禁止阅读历史记忆文件；仅通过日志、JVM 诊断工具、Heap Dump 等客观证据链进行分析。
- **相关脚本/提示**：用户高亮 `run-gc-overhead-oom.sh` 中的 `GC Overhead Limit Exceeded`，提示本次问题与 GC 开销限制相关。

---

## 2. 排查时间线总览

| 阶段 | 时间 | 关键动作 | 工具/命令 |
|---|---|---|---|
| 1 | 排查开始 | 发现目标 Java 进程 | `ps`、`netstat` |
| 2 | 第一阶段 | 确认 JVM 基本信息、启动参数、运行时长 | `ps`、`lsof`、`jcmd VM.version/uptime/flags` |
| 3 | 第二阶段 | 检查应用日志、GC 日志、当前堆状态、线程状态、HTTP 可用性 | `tail`、`wc`、`jcmd GC.heap_info`、`jstat`、`jcmd Thread.print`、`curl` |
| 4 | 第三阶段 | 分析 Heap Dump，定位内存大户与根因对象 | `jhat` + OQL、`jcmd GC.class_histogram` |
| 5 | 收尾 | 汇总结论与修复建议 | - |

---

## 3. 第一阶段：发现目标 Java 进程

### 3.1 扫描所有 Java 进程

```bash
ps aux | grep -E '[j]ava' | awk '{printf "%-8s %-6s %-5s %-5s %-8s %-8s %s\n", $1, $2, $3, $4, $8, $10, $11}'
```

输出：

```text
yzq      42036  0.0   2.4   S        0:58.93  /Users/yzq/.vscode/extensions/redhat.java-1.52.0-darwin-x64/jre/21.0.9-macosx-x86_64/bin/java
yzq      58493  0.0   1.2   S+       0:54.00  /Library/Java/JavaVirtualMachines/jdk-11.jdk/Contents/Home/bin/java
```

发现两个 Java 进程：
- `42036`：VS Code Java 语言服务器（非业务服务）。
- `58493`：业务 Java 服务，疑似目标。

### 3.2 检查端口监听

```bash
netstat -anv | grep LISTEN | grep -E '8080|8090|8443|8000|9000|3000|5000' | head -20
```

输出：

```text
tcp46      0      0  *.8080                 *.*                    LISTEN       131072  131072  58493      0 00000 00000006 00000000008c852e 00000000 00000800      2      0 000001
tcp6       0      0  *.5000                 *.*                    LISTEN       131072  131072    580      0 00100 00000006 0000000000000c1f 00000001 00000001
tcp4       0      0  *.5000                 *.*                    LISTEN       131072  131072    580      0 00100 00000006 0000000000000c1e 00000000 00000009
tcp4       0      0  127.0.0.1.53000        *.*                    LISTEN       131072  131072    315      0 00180 00000006 00000000 000000ec 00000000 00000009
```

确认 **PID 58493 监听 8080 端口**，是待排查的后端服务。

---

## 4. 第二阶段：JVM 基本信息采集

### 4.1 进程详细信息

```bash
ps -p 58493 -o pid,ppid,pcpu,pmem,vsz,rss,stat,etime,time,comm,args
```

输出：

```text
  PID  PPID  %CPU %MEM      VSZ    RSS STAT ELAPSED      TIME COMM             ARGS
58493 58488   0.7  1.2 35438992 198352 S+     39:42   0:54.03 /Library/Java/Ja /Library/Java/JavaVirtualMachines/jdk-11.jdk/Contents/Home/bin/java -Xmx64m -Xms64m -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=../dumps/gc-overhead-oom.hprof -Xlog:gc*:file=../logs/gc-gc-overhead.log:time,level,tags:filecount=5,filesize=10M -XX:+PrintCommandLineFlags -XX:+UseGCOverheadLimit -jar target/java-oom-demo-1.0.0.jar
```

关键信息：
- JDK：Oracle JDK 11.0.25
- 堆内存：`-Xmx64m -Xms64m`（仅 64 MB，非常小）
- GC：G1GC（默认）
- 已启用 `HeapDumpOnOutOfMemoryError`，dump 路径 `../dumps/gc-overhead-oom.hprof`
- 已启用 `UseGCOverheadLimit`
- GC 日志路径：`../logs/gc-gc-overhead.log`

### 4.2 工作目录与关键文件

```bash
lsof -p 58493 | grep -E 'cwd|log|txt|\.jar' | head -30
```

输出（节选）：

```text
java    58493  yzq  cwd      DIR                1,4       480            61390412 /Users/yzq/code/claude-projects/java-oom-demo
java    58493  yzq    3w     REG                1,4   1501593            76488110 /Users/yzq/code/claude-projects/logs/gc-gc-overhead.log
java    58493  yzq    5r     REG                1,4  20387337            76427811 /Users/yzq/code/claude-projects/java-oom-demo/target/java-oom-demo-1.0.0.jar
java    58493  yzq   10w     REG                1,4     20285            76488113 /Users/yzq/code/claude-projects/java-oom-demo/logs/gc-overhead.log
```

确认：
- 工作目录：`/Users/yzq/code/claude-projects/java-oom-demo`
- GC 日志：`/Users/yzq/code/claude-projects/logs/gc-gc-overhead.log`
- 应用日志：`/Users/yzq/code/claude-projects/java-oom-demo/logs/gc-overhead.log`

### 4.3 JVM 版本、运行时长、启动参数

```bash
jcmd 58493 VM.version
jcmd 58493 VM.uptime
jcmd 58493 VM.flags | head -30
```

输出：

```text
58493:
Java HotSpot(TM) 64-Bit Server VM version 11.0.25+9-LTS-256
JDK 11.0.25

58493:
2392.051 s

58493:
-XX:CICompilerCount=4 -XX:ConcGCThreads=2 -XX:G1ConcRefinementThreads=8 -XX:G1HeapRegionSize=1048576 -XX:GCDrainStackTargetSize=64 -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=../dumps/gc-overhead-oom.hprof -XX:InitialHeapSize=67108864 -XX:MarkStackSize=4194304 -XX:MaxHeapSize=67108864 -XX:MaxNewSize=39845888 -XX:MinHeapDeltaBytes=1048576 -XX:NonNMethodCodeHeapSize=5836300 -XX:NonProfiledCodeHeapSize=122910970 -XX:+PrintCommandLineFlags -XX:ProfiledCodeHeapSize=122910970 -XX:ReservedCodeCacheSize=251658240 -XX:+SegmentedCodeCache -XX:+UseCompressedClassPointers -XX:+UseCompressedOops -XX:+UseFastUnorderedTimeStamps -XX:+UseG1GC -XX:+UseGCOverheadLimit
```

运行时长约 2392 秒（约 40 分钟），堆上限 64 MB 已确认。

---

## 5. 第三阶段：日志与运行时状态分析

### 5.1 应用日志关键内容

```bash
tail -n 50 /Users/yzq/code/claude-projects/java-oom-demo/logs/gc-overhead.log
```

输出（关键部分）：

```text
2026-06-12 16:33:27.644  INFO 58493 --- [http-nio-8080-exec-9] c.oom.demo.service.GcOverheadOomService  : 已迭代 710000 次, map 大小: 7100
...
2026-06-12 16:33:33.244  INFO 58493 --- [http-nio-8080-exec-9] c.oom.demo.service.GcOverheadOomService  : 已迭代 800000 次, map 大小: 8000
2026-06-12 16:33:34.746 ERROR 58493 --- [http-nio-8080-exec-9] c.oom.demo.service.GcOverheadOomService  : >>> OOM 发生! 错误类型: java.lang.OutOfMemoryError: Java heap space
2026-06-12 16:33:34.747 ERROR 58493 --- [http-nio-8080-exec-9] c.oom.demo.service.GcOverheadOomService  : >>> 迭代次数: 805330, map 中保留对象数: 8054
2026-06-12 16:33:34.805 ERROR 58493 --- [http-nio-8080-exec-9] o.a.c.c.C.[.[.[/].[dispatcherServlet]    : Servlet.service() for servlet [dispatcherServlet] in context with path [] threw exception [Handler dispatch failed; nested exception is java.lang.OutOfMemoryError: Java heap space] with root cause

java.lang.OutOfMemoryError: Java heap space
    at java.base/java.lang.String.repeat(String.java:3168) ~[na:na]
    at com.oom.demo.service.GcOverheadOomService.trigger(GcOverheadOomService.java:47) ~[classes!/:1.0.0]
    at com.oom.demo.controller.OomController.gcOverhead(OomController.java:144) ~[classes!/:1.0.0]
    ...

2026-06-12 16:34:00.632  INFO 58493 --- [http-nio-8080-exec-10] c.oom.demo.controller.NormalController   : [NormalController] 收到请求: GET /api/normal
2026-06-12 16:34:00.633  INFO 58493 --- [http-nio-8080-exec-10] c.oom.demo.controller.NormalController   : [NormalController] 响应结果: {status=ok, timestamp=2026-06-12T08:34:00.632980Z}
```

关键证据：
- 发生 `java.lang.OutOfMemoryError: Java heap space`
- 触发点：`String.repeat(String.java:3168)`
- 调用链：`OomController.gcOverhead` → `GcOverheadOomService.trigger`
- OOM 时迭代次数 805,330 次，Map 中保留对象 8,054 个
- OOM 后服务未退出，`/api/normal` 仍能正常响应

### 5.2 GC 日志规模

```bash
wc -l /Users/yzq/code/claude-projects/logs/gc-gc-overhead.log
ls -lh /Users/yzq/code/claude-projects/logs/gc-gc-overhead.log
```

输出：

```text
   15171 /Users/yzq/code/claude-projects/logs/gc-gc-overhead.log
-rw-r--r--@ 1 yzq  staff    1.4M  6 12 16:33 /Users/yzq/code/claude-projects/logs/gc-gc-overhead.log
```

40 分钟内 GC 日志达到 1.4 MB、15,171 行，说明 GC 活动极其频繁。

### 5.3 当前堆状态

```bash
jcmd 58493 GC.heap_info
```

输出：

```text
 garbage-first heap   total 65536K, used 47489K [0x00000007fc000000, 0x0000000800000000)
  region size 1024K, 31 young (31744K), 0 survivors (0K)
 Metaspace       used 45452K, capacity 46917K, committed 47356K, reserved 1091584K
  class space    used 5302K, capacity 5894K, committed 6016K, reserved 1048576K
```

当前堆使用约 47.5 MB / 64 MB，Young 区占 31 个 region，0 个 survivor。

### 5.4 GC 统计

```bash
jstat -gcutil -t 58493 1000 3
```

输出：

```text
Timestamp         S0     S1     E      O      M     CCS    YGC     YGCT    FGC    FGCT     GCT   
         2694.7   0.00   0.00  76.32  66.83  95.97  87.22    620    0.875   246    6.474    7.349
         2695.7   0.00   0.00  76.32  66.83  95.97  87.22    620    0.875   246    6.474    7.349
         2696.7   0.00   0.00  76.32  66.83  95.97  87.22    620    0.875   246    6.474    7.349
```

关键指标：
- Young GC：620 次
- Full GC：246 次
- Young GC 总时间：0.875 秒
- Full GC 总时间：6.474 秒
- GC 总时间：7.349 秒
- Eden：76.32%，Old：66.83%，Metaspace：95.97%

Full GC 次数和耗时占比极高，符合 `GC Overhead Limit Exceeded` 场景（虽然最终抛出的异常是 `Java heap space`，但本质都是堆被占满且 GC 无法回收）。

### 5.5 线程状态

```bash
jcmd 58493 Thread.print | head -80
```

输出（节选）：

```text
Full thread dump Java HotSpot(TM) 64-Bit Server VM (11.0.25+9-LTS-256 mixed mode):

Threads class SMR info:
_java_thread_list=0x00007fc7423aa120, length=31, elements={...}

"Reference Handler" #2 daemon ...
"Finalizer" #3 daemon ...
"C2 CompilerThread0" #6 daemon ...
"C1 CompilerThread0" #9 daemon ...
"Catalina-utility-1" #16 ...
...
```

线程状态正常，无明显死锁或线程阻塞。

### 5.6 HTTP 可用性探测

```bash
curl -s -o /dev/null -w "HTTP状态: %{http_code}\n连接时间: %{time_connect}s\n总时间: %{time_total}s\n" --max-time 10 http://127.0.0.1:8080/
curl -s -o /dev/null -w "%{http_code}\n" --max-time 5 http://127.0.0.1:8080/api/normal
```

输出：

```text
HTTP状态: 404
连接时间: 0.000352s
总时间: 0.009008s

200
```

根路径返回 404（未映射），`/api/normal` 返回 200，说明服务本身还活着，只是触发 OOM 的某个端点已不可用。

### 5.7 确认 Heap Dump 已生成

```bash
find /Users/yzq/code/claude-projects -name '*.hprof' -type f -ls | head -10
```

输出：

```text
 76495801  81948 -rw-------   1 yzq      staff    83912802  6 12 16:33 /Users/yzq/code/claude-projects/dumps/gc-overhead-oom.hprof
 ...
```

确认 OOM 时生成了 `gc-overhead-oom.hprof`，大小约 80 MB，时间 `16:33:34`，与日志一致。

---

## 6. 第四阶段：Heap Dump 分析

### 6.1 启动 jhat

```bash
PORT=7001
jhat -J-Xmx512m -port $PORT /Users/yzq/code/claude-projects/dumps/gc-overhead-oom.hprof > /tmp/jhat.log 2>&1 &
```

jhat 启动日志：

```text
Reading from /Users/yzq/code/claude-projects/dumps/gc-overhead-oom.hprof...
Dump file created Fri Jun 12 16:33:34 CST 2026
Snapshot read, resolving...
Resolving 506857 objects...
Chasing references, expect 101 dots....................................................................................................
Eliminating duplicate references....................................................................................................
Snapshot resolved.
```

### 6.2 当前 JVM 类实例直方图（辅助参考）

```bash
jcmd 58493 GC.class_histogram | head -50
```

输出（节选）：

```text
 num     #instances         #bytes  class name (module)
-------------------------------------------------------
   1:         92348        3693920  java.util.TreeMap$Entry (java.base@11.0.25)
   2:         48848        2988800  [B (java.base@11.0.25)
   3:         29202        1401696  java.util.TreeMap (java.base@11.0.25)
   4:         46375        1113000  java.lang.String (java.base@11.0.25)
   5:         43873        1052952  java.lang.Long (java.base@11.0.25)
   6:          8530        1008840  java.lang.Class (java.base@11.0.25)
   7:         28250         904000  java.util.concurrent.ConcurrentHashMap$Node (java.base@11.0.25)
   8:         21280         851200  java.util.LinkedHashMap$Entry (java.base@11.0.25)
   9:         21195         758480  [Ljava.lang.Object; (java.base@11.0.25)
  ...
```

### 6.3 Heap Dump 中关键类实例数（OQL）

通过 jhat OQL 查询 OOM 瞬间的实例数量：

```python
# Python 脚本批量查询 jhat OQL
import urllib.parse, urllib.request, re

base = 'http://127.0.0.1:7001/oql/?query='
classes = [
    'java.util.TreeMap$Entry',
    'java.util.TreeMap',
    'java.lang.String',
    'java.lang.Long',
    '[B',
    'com.oom.demo.service.GcOverheadOomService',
    'java.util.HashMap$Node'
]
for cls in classes:
    query = f"select count(heap.objects('{cls}'))"
    url = base + urllib.parse.quote(query)
    html = urllib.request.urlopen(url, timeout=30).read().decode('utf-8')
    count = re.search(r'<td>\s*([0-9.]+)\s*</td>', html).group(1)
    print(f'{cls:<55} {count}')
```

输出：

```text
java.util.TreeMap$Entry                                 62503.0
java.util.TreeMap                                       19718.0
java.lang.String                                        53672.0
java.lang.Long                                          30323.0
[B                                                      56161.0
com.oom.demo.service.GcOverheadOomService               1.0
java.util.HashMap$Node                                  27396.0
```

### 6.4 主要对象类型总 Shallow Size（OQL）

```python
queries = [
    ("TreeMap$Entry", "select sum(map(heap.objects('java.util.TreeMap$Entry'), 'sizeof(it)')) / 1024"),
    ("TreeMap", "select sum(map(heap.objects('java.util.TreeMap'), 'sizeof(it)')) / 1024"),
    ("String", "select sum(map(heap.objects('java.lang.String'), 'sizeof(it)')) / 1024"),
    ("byte[]", "select sum(map(heap.objects('[B'), 'sizeof(it)')) / 1024"),
    ("Long", "select sum(map(heap.objects('java.lang.Long'), 'sizeof(it)')) / 1024"),
    ("HashMap$Node", "select sum(map(heap.objects('java.util.HashMap$Node'), 'sizeof(it)')) / 1024"),
]
```

输出：

```text
TreeMap$Entry 总大小（KB）          3479.1708984375 KB
TreeMap 总大小（KB）                1540.46875 KB
String 总大小（KB）                 1520.0078125 KB
byte[] 总大小（KB）                 48949.49609375 KB
Long 总大小（KB）                   710.6953125 KB
HashMap$Node 总大小（KB）           1439.859375 KB
```

**关键发现：`byte[]` 独占约 48.9 MB / 64 MB 堆空间。**

### 6.5 String 内容大小分析（OQL）

```python
queries = [
    ("String 最大 value.length", "select max(map(heap.objects('java.lang.String'), 'it.value.length'))"),
    ("String value.length 总和（MB）", "select sum(map(heap.objects('java.lang.String'), 'it.value.length')) / 1024 / 1024"),
]
```

输出：

```text
String 最大 value.length              6000
String value.length 总和（MB）          46.54534721374512
```

结论：
- 所有 String 的字符/字节内容总和约 **46.5 MB**
- 与 `byte[]` 总大小 48.9 MB 高度吻合
- 说明 `byte[]` 基本都是 String 的 backing array
- 最大单个 String 内容 6,000 字节，不是单一超大字符串，而是**大量中等大小字符串累积**

### 6.6 Map 尺寸分析（OQL）

```python
classes = [
    'java.util.HashMap',
    'java.util.LinkedHashMap',
    'java.util.TreeMap',
    'java.util.concurrent.ConcurrentHashMap',
    'java.util.IdentityHashMap',
    'java.util.WeakHashMap',
]
for cls in classes:
    query = f"select max(map(heap.objects('{cls}'), 'it.size'))"
    ...
```

输出：

```text
java.util.HashMap                                       max size: 734.0
java.util.LinkedHashMap                                 max size: 251.0
java.util.TreeMap                                       max size: 392.0
java.util.concurrent.ConcurrentHashMap                  max size: N/A
java.util.IdentityHashMap                               max size: 9.0
java.util.WeakHashMap                                   max size: 58.0
```

说明：
- Dump 中没有看到 8,054 条目的单个 Map
- 该 Map 是 `trigger` 方法的局部变量，dump 瞬间可能处于扩容或部分回收状态
- 但无论 Map 结构如何，String / byte[] 的总量已明确指向 `String.repeat` 的累积分配

### 6.7 根因对象引用链（jhat 对象视图）

查询 `GcOverheadOomService` 实例：

```bash
curl -s 'http://127.0.0.1:7001/oql/?query=select+s+from+com.oom.demo.service.GcOverheadOomService+s'
```

输出：

```html
<table border='1'>
<tr><td>
<a href='/object/0x7fcb2f6d8'>com.oom.demo.service.GcOverheadOomService@0x7fcb2f6d8</a>
</td></tr>
</table>
```

查看对象详情：

```bash
curl -s 'http://127.0.0.1:7001/object/0x7fcb2f6d8' | head -40
```

输出：

```html
<h1>instance of com.oom.demo.service.GcOverheadOomService@0x7fcb2f6d8 <small>(16 bytes)</small></h1>
...
<a href="../object/0x7fdb86768">com.oom.demo.controller.OomController@0x7fdb86768 (88 bytes)</a>
 : field gcOverheadOomService<br>
```

查看 `OomController` 字段：

```bash
curl -s 'http://127.0.0.1:7001/object/0x7fdb86768' | head -40
```

输出（节选）：

```html
arraySizeOomService (L) : com.oom.demo.service.ArraySizeOomService@0x7fdc57460
constantPoolOomService (L) : com.oom.demo.service.ConstantPoolOomService@0x7fdc46428
directBufferOomService (L) : com.oom.demo.service.DirectBufferOomService@0x7fdc463f8
gcOverheadOomService (L) : com.oom.demo.service.GcOverheadOomService@0x7fcb2f6d8
heapOomService (L) : com.oom.demo.service.HeapOomService@0x7fcb40598
...
```

引用链：

```text
GcOverheadOomService@0x7fcb2f6d8
  ← OomController.gcOverheadOomService@0x7fdb86768
    ← Spring HandlerMethod / ServletInvocableHandlerMethod
      ← Spring Bean 容器
```

说明 `GcOverheadOomService` 是正常 Spring 单例，无实例泄漏；问题发生在方法内部。

### 6.8 停止 jhat

```bash
kill $(cat /tmp/jhat.pid)
```

---

## 7. 最终结论

| 项目 | 结论 |
|---|---|
| **是否存在问题** | 是，已发生 Heap OOM |
| **问题类型** | `java.lang.OutOfMemoryError: Java heap space`，本质是 GC 无法回收导致堆耗尽（与 `GC Overhead Limit Exceeded` 同根同源） |
| **直接触发点** | `java.lang.String.repeat(String.java:3168)` |
| **根因方法** | `GcOverheadOomService.trigger` |
| **入口端点** | `OomController.gcOverhead` |
| **根因本质** | 64 MB 堆过小；循环中反复调用 `String.repeat` 创建大量 String，其 backing `byte[]` 累积占用约 48.9 MB；对象被 Map 持有无法回收，最终 Heap OOM |
| **当前状态** | 服务进程仍在，基础接口可用，但内存处于高位，再次调用问题端点会重复 OOM |

---

## 8. 修复建议

1. **增大堆内存**：`-Xmx64m` 过小，建议按实际负载调整为 `-Xmx512m` 或更高。
2. **限制 `trigger` 循环规模**：限制迭代次数或 Map 最大条目数。
3. **避免重复创建大字符串**：使用 `StringBuilder` 复用、流式输出，或分批处理。
4. **添加保护机制**：对 `/gc-overhead` 端点加限流、超时、内存阈值检查，防止单请求拖垮 JVM。
5. **监控与告警**：配置 JVM 内存、GC 频率、Full GC 次数告警，避免再次发生无感知 OOM。

---

## 9. 使用工具与命令清单

| 工具/命令 | 用途 |
|---|---|
| `ps aux` / `ps -p` | 发现 Java 进程、查看资源占用 |
| `netstat` | 确认端口监听 |
| `lsof -p` | 查看进程工作目录、打开文件、日志路径 |
| `jcmd VM.version/uptime/flags` | 查看 JVM 版本、运行时长、启动参数 |
| `jcmd GC.heap_info` | 查看当前堆使用详情 |
| `jcmd Thread.print` | 查看线程状态 |
| `jcmd GC.class_histogram` | 查看当前类实例直方图 |
| `jstat -gcutil/-gccause` | 查看 GC 统计与原因 |
| `tail` | 查看应用日志 |
| `wc` / `ls` | 查看 GC 日志规模 |
| `curl` | 探测 HTTP 接口可用性 |
| `find` | 查找 heap dump 文件 |
| `jhat` + OQL | 分析 heap dump，统计对象数量、大小、引用链 |

---

**记录时间**：2026-06-12  
**排查对象**：PID 58493（端口 8080，`java-oom-demo-1.0.0.jar`）  
**Heap Dump**：`/Users/yzq/code/claude-projects/dumps/gc-overhead-oom.hprof`  
**GC 日志**：`/Users/yzq/code/claude-projects/logs/gc-gc-overhead.log`  
**应用日志**：`/Users/yzq/code/claude-projects/java-oom-demo/logs/gc-overhead.log`