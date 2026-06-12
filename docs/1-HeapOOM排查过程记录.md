# Java 后端服务 OOM 排查过程记录

## 背景
- 目标服务：监听端口 8080 的 Java 后端服务
- 异常症状：怀疑出现内存异常 / OOM
- 排查约束：不阅读服务源代码，不阅读记忆文件，仅从进程、日志、JVM 指标层面定位问题

## 最终结论
**端口 8080 的 Java 服务确实发生了 `java.lang.OutOfMemoryError: Java heap space`。**
- 问题类型：Java 堆内存溢出
- 根因：JVM 堆内存仅配置 128MB，且应用逻辑持续向静态 List 添加 1MB 的 byte 数组，导致无法被 GC 回收
- 具体位置：`com.oom.demo.service.HeapOomService.trigger`（HeapOomService.java:55），由 `com.oom.demo.controller.OomController.heap`（OomController.java:138）通过 HTTP 调用触发

---

## 排查时间线

### 步骤 1：确认异常症状与服务标识
- 与用户确认：症状为「内存/OOM」，服务标识为「端口 8080」
- 结论：明确排查目标为监听 8080 端口的 Java 进程

---

### 步骤 2：定位监听 8080 的 Java 进程

#### 命令
```bash
lsof -i:8080 -P -n 2>/dev/null || netstat -anv 2>/dev/null | grep -E '\.8080\s' || ss -ltnp 2>/dev/null | grep ':8080'
```

#### 输出
```
COMMAND   PID USER   FD   TYPE             DEVICE SIZE/OFF NODE NAME
java    91894  yzq   13u  IPv6 0xe73a7d0efd08091d      0t0  TCP *:8080 (LISTEN)
```

#### 结论
- 找到目标进程 PID：**91894**
- 服务正在监听 8080 端口

---

### 步骤 3：查看所有 Java 进程，确认目标进程详情

#### 命令
```bash
ps -ef | grep -i java | grep -v grep
```

#### 输出
```
  501 91894 91889   0 12:28下午 ttys065    0:15.48 /Library/Java/JavaVirtualMachines/jdk-11.jdk/Contents/Home/bin/java -Xmx128m -Xms128m -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=../dumps/heap-oom.hprof -Xlog:gc*:file=../logs/gc-heap.log:time,level,tags:filecount=5,filesize=10M -XX:+PrintCommandLineFlags -jar target/java-oom-demo-1.0.0.jar
```

#### 结论
- 进程运行的是 `target/java-oom-demo-1.0.0.jar`
- JDK 版本：JDK 11
- **关键 JVM 参数**：
  - `-Xmx128m -Xms128m`：堆内存仅 128MB
  - `-XX:+HeapDumpOnOutOfMemoryError`：OOM 时生成 heap dump
  - `-XX:HeapDumpPath=../dumps/heap-oom.hprof`
  - `-Xlog:gc*:file=../logs/gc-heap.log`
- 疑点：线上服务通常不会只配置 128MB 堆内存

---

### 步骤 4：获取进程工作目录

#### 命令
```bash
lsof -a -p 91894 -d cwd 2>/dev/null | tail -n +2
```

#### 输出
```
java    91894  yzq  cwd    DIR    1,4      480 61390412 /Users/yzq/code/claude-projects/java-oom-demo
```

#### 结论
- 工作目录：`/Users/yzq/code/claude-projects/java-oom-demo`
- heap dump 实际路径：`/Users/yzq/code/claude-projects/dumps/heap-oom.hprof`
- GC 日志实际路径：`/Users/yzq/code/claude-projects/logs/gc-heap.log`

---

### 步骤 5：查看 JVM GC 统计

#### 命令
```bash
jstat -gc 91894 1000 5
```

#### 输出
```
 S0C    S1C    S0U    S1U      EC       EU        OC         OU       MC     MU    CCSC   CCSU   YGC     YGCT    FGC    FGCT     GCT
 0.0    0.0    0.0    0.0    3072.0    0.0     128000.0   127740.1  44544.0 42934.0 5632.0 5067.2     11    0.088   7      0.151    0.239
 0.0    0.0    0.0    0.0    3072.0    0.0     128000.0   127740.1  44544.0 42934.0 5632.0 5067.2     11    0.088   7      0.151    0.239
 ...
```

#### 关键指标
- 老年代总容量 OC：128000 KB ≈ 125 MB
- 老年代已使用 OU：127740.1 KB ≈ 124.7 MB
- 新生代 Eden EC：3072 KB = 3 MB
- Young GC 次数：11 次，耗时 0.088s
- Full GC 次数：7 次，耗时 0.151s

#### 结论
- 老年代几乎被占满（124.7/125 MB）
- 已发生多次 Full GC
- 堆内存处于紧张状态

---

### 步骤 6：查看进程 CPU/内存占用

#### 命令
```bash
ps -o pid,ppid,pcpu,pmem,rss,vsz,etime,command -p 91894
```

#### 输出
```
PID  PPID  %CPU %MEM    RSS      VSZ ELAPSED COMMAND
91894 91889   0.0  1.6 272860 35513564   15:01 /Library/Java/JavaVirtualMachines/jdk-11.jdk/Contents/Home/bin/java -Xmx128m -Xms128m ...
```

#### 结论
- 当前 CPU 0%，进程处于不活跃状态
- RSS 约 266MB，VSZ 35GB（虚拟内存正常）
- 运行时间约 15 分钟

---

### 步骤 7：检查 dumps 和 logs 目录

#### 命令
```bash
ls -lah /Users/yzq/code/claude-projects/dumps/ /Users/yzq/code/claude-projects/logs/
```

#### 输出
```
/Users/yzq/code/claude-projects/dumps/:
-rw-------@  1 yzq  staff    80M  6 12 12:32 heap-oom.hprof

/Users/yzq/code/claude-projects/logs/:
-rw-r--r--@  1 yzq  staff   35K  6 12 12:34 gc-heap.log
```

#### 结论
- **heap dump 文件已生成（80MB），说明已经发生过 OOM**
- GC 日志存在，可用于进一步分析

---

### 步骤 8：查看 GC 日志

#### 命令
```bash
tail -n 100 /Users/yzq/code/claude-projects/logs/gc-heap.log | tail -n 50
```

#### 关键输出
```
[2026-06-12T12:32:23.112+0800][info][gc             ] GC(19) Pause Young (Normal) (G1 Evacuation Pause) 126M->126M(128M) 2.625ms
[2026-06-12T12:32:23.131+0800][info][gc             ] GC(20) Pause Full (G1 Evacuation Pause) 126M->124M(128M) 18.241ms
[2026-06-12T12:34:48.685+0800][info][gc             ] GC(21) Pause Full (Heap Inspection Initiated GC) 125M->124M(128M) 22.806ms
[2026-06-12T12:34:48.685+0800][info][gc,heap        ] GC(21) Humongous regions: 114->114
```

#### 结论
- Young GC 后内存几乎无下降（126M->126M）
- Full GC 后仅释放 1-2MB（126M->124M），回收效率极差
- **114 个 Humongous regions 持续存在**，说明存在大量大对象

---

### 步骤 9：查看堆中对象分布

#### 命令
```bash
jmap -histo 91894 | head -n 30
```

#### 输出
```
 num     #instances         #bytes  class name (module)
-------------------------------------------------------
   1:         45281       62567016  [B (java.base@11.0.25)
   2:         42726        1025424  java.lang.String
   3:          8121         960744  java.lang.Class
   4:         27407         877024  java.util.concurrent.ConcurrentHashMap$Node
   ...
```

#### 结论
- `[B`（byte 数组）占用了 **62,567,016 bytes ≈ 59.7 MB**，是堆内存最大消耗者
- 实例数 45,281 个
- 与 1MB 大对象分配现象高度吻合

---

### 步骤 10：查看线程状态

#### 命令
```bash
jcmd 91894 Thread.print | grep -E 'java.lang.Thread.State:|at ' | head -n 50
```

#### 关键输出
- 存在 Tomcat 工作线程（`org.apache.tomcat.util.threads.TaskThread$WrappingRunnable.run`）
- 未发现明显死锁
- 没有线程正在处理阻塞中的请求

#### 结论
- Web 服务运行在 Tomcat 中
- 当前线程状态正常，无死锁

---

### 步骤 11：查看应用日志

#### 命令
```bash
tail -n 100 /Users/yzq/code/claude-projects/java-oom-demo/logs/heap.log
grep -iE 'outofmemory|exception|error|oom|caused by' /Users/yzq/code/claude-projects/java-oom-demo/logs/heap.log | tail -n 50
```

#### 关键输出
```
2026-06-12 12:32:22.630  WARN 91894 --- [http-nio-8080-exec-7] com.oom.demo.service.HeapOomService      : === 场景1: Java Heap Space OOM 触发 (已修复版本) ===
2026-06-12 12:32:22.633  WARN 91894 --- [http-nio-8080-exec-7] com.oom.demo.service.HeapOomService      : 向静态 List 分配 1MB 数组, 最大容量限制: 50MB
2026-06-12 12:32:22.649  INFO 91894 --- [http-nio-8080-exec-7] com.oom.demo.service.HeapOomService      : 已分配 20 MB, 当前容器大小: 20 MB
2026-06-12 12:32:22.668  INFO 91894 --- [http-nio-8080-exec-7] com.oom.demo.service.HeapOomService      : 已分配 40 MB, 当前容器大小: 40 MB
2026-06-12 12:32:23.033 ERROR 91894 --- [http-nio-8080-exec-7] com.oom.demo.service.HeapOomService      : >>> OOM 发生! 错误类型: java.lang.OutOfMemoryError: Java heap space

java.lang.OutOfMemoryError: Java heap space
	at com.oom.demo.service.HeapOomService.trigger(HeapOomService.java:55) ~[classes!/:1.0.0]
	at com.oom.demo.controller.OomController.heap(OomController.java:138) ~[classes!/:1.0.0]
```

#### 结论
- **明确发生 `java.lang.OutOfMemoryError: Java heap space`**
- 触发逻辑：向静态 List 分配 1MB 数组，每次分配累计，到 40MB 时堆满触发 OOM
- 直接异常位置：`HeapOomService.trigger` 第 55 行
- HTTP 入口：`OomController.heap` 第 138 行

---

## 完整证据链

| 证据类型 | 命令/来源 | 关键发现 |
|---------|----------|---------|
| 进程定位 | `lsof -i:8080` | PID 91894 监听 8080 |
| JVM 参数 | `ps -ef` | `-Xmx128m -Xms128m`，堆仅 128MB |
| 堆 dump | `ls -lah ../dumps/` | 已生成 80MB 的 heap-oom.hprof |
| GC 统计 | `jstat -gc` | 老年代 124.7/125 MB，7 次 Full GC |
| GC 日志 | `tail gc-heap.log` | Full GC 仅释放 1-2MB，114 个 Humongous regions |
| 对象统计 | `jmap -histo` | byte 数组占用约 60MB |
| 线程状态 | `jcmd Thread.print` | Tomcat 线程正常，无死锁 |
| 应用日志 | `heap.log` | 明确 OOM 堆栈和触发逻辑 |

---

## 建议修复方向

1. **调整 JVM 堆内存参数**
   - 根据实际负载将 `-Xmx` 调整到合理值（如 512MB/1GB/2GB）
   - 建议 `-Xms = -Xmx`，避免运行时堆扩缩容

2. **修复内存泄漏**
   - 检查 `HeapOomService` 中的静态 List
   - 改为局部变量，或限制容量，或使用弱引用/定时清理机制

3. **优化大对象分配**
   - 避免一次性分配 1MB 的 byte 数组
   - 改用流式处理或分页处理

4. **监控与告警**
   - 配置堆使用率、GC 频率/耗时、OOM 事件监控
   - 配置 heap dump 保留策略

5. **压测验证**
   - 修复后通过 `jmap`、`jstat`、GC 日志和压测验证无内存持续增长

---

记录时间：2026-06-12