# Metaspace OOM 排查过程记录

**排查时间**：2026-06-12  
**目标**：定位当前运行的某个 Java 后端服务是否存在异常，若存在则确定问题类型、原因和具体位置。  
**约束**：不阅读服务源码；不阅读记忆文件。  
**采用方法**：`superpowers:systematic-debugging` skill，按“先取证、再定位根因”的顺序执行。

---

## 1. 定位目标 Java 服务

### 1.1 列出所有 Java 进程

```bash
ps aux | grep '[j]ava'
```

输出：

```
yzq              42036   0.0  1.3 37691788 216300   ??  S     2:12下午   1:05.33 /Users/yzq/.vscode/extensions/redhat.java-1.52.0-darwin-x64/jre/21.0.9-macosx-x86_64/bin/java ... eclipse.jdt.ls ...
yzq              88219   0.0  2.1 34678128 352240 s009  S+    7:17下午   0:26.79 /Library/Java/JavaVirtualMachines/jdk-11.jdk/Contents/Home/bin/java -Xmx256m -Xms256m -XX:MaxMetaspaceSize=64m -XX:MetaspaceSize=64m -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=../dumps/metaspace-oom.hprof -Xlog:gc*:file=../logs/gc-metaspace.log:time,level,tags:filecount=5,filesize=10M -XX:+PrintCommandLineFlags -jar target/java-oom-demo-1.0.0.jar
```

### 1.2 使用 jps 确认

```bash
jps -l 2>/dev/null || echo 'jps not available'
```

输出：

```
93651 sun.tools.jps.Jps
42036 /Users/yzq/.vscode/extensions/redhat.java-1.52.0-darwin-x64/server/plugins/org.eclipse.equinox.launcher_1.7.100.v20251111-0406.jar
88219 target/java-oom-demo-1.0.0.jar
88844 sun.tools.jconsole.JConsole
```

**判断**：PID 42036 是 VS Code JDT LS；PID 88844 是 JConsole。目标服务为 **PID 88219**，运行的是 `java-oom-demo-1.0.0.jar`，启动参数里已经显式限制 `MaxMetaspaceSize=64m`。

---

## 2. 运行时指标采集

### 2.1 进程 CPU / 内存概况

```bash
top -pid 88219 -l 1 -n 20
```

关键行：

```
PID    COMMAND %CPU TIME     #TH #WQ #PORTS MEM  PURG CMPRS PGRP  PPID  STATE    ...
88219  java    0.0  00:26.96 50  1   187    296M 0B   1760K 88214 88214 sleeping ...
```

说明：当前 CPU 为 0%，进程还活着，但 MEM 296 MB（已超过 -Xmx256m，包含 native 内存）。

### 2.2 GC 利用率

```bash
jstat -gcutil 88219 1000 3
```

输出：

```
  S0     S1     E      O      M     CCS    YGC     YGCT    FGC    FGCT     GCT
  0.00   0.00   7.45  14.93  96.15  89.57     13    0.078    13    0.390    0.468
  0.00   0.00   7.45  14.93  96.15  89.57     13    0.078    13    0.390    0.468
  0.00   0.00   7.45  14.93  96.15  89.57     13    0.078    13    0.390    0.468
```

说明：
- `M`（Metaspace）使用率 **96.15%**；
- `CCS`（CompressedClassSpace）使用率 **89.57%**；
- 已发生 13 次 Young GC 和 13 次 Full GC。

### 2.3 堆摘要尝试

```bash
jmap -heap 88219 2>/dev/null || echo 'jmap heap failed'
```

输出：

```
Attaching to process ID 88219, please wait...
jmap heap failed
```

说明：进程已处于不稳定状态，`jmap -heap` 无法完成。

### 2.4 监听端口与网络连接

```bash
lsof -Pan -p 88219 -i 2>/dev/null | head -30
```

输出：

```
COMMAND   PID USER   FD   TYPE             DEVICE SIZE/OFF NODE NAME
java    88219  yzq   13u  IPv6 0xe73a7d0efe0be11d      0t0  TCP *:8080 (LISTEN)
java    88219  yzq   19u  IPv6 0xe73a7d0efc4a391d      0t0  TCP 127.0.0.1:8080->127.0.0.1:62490 (ESTABLISHED)
java    88219  yzq   20u  IPv6 0xe73a7d0efc00d11d      0t0  TCP *:62238 (LISTEN)
java    88219  yzq   22u  IPv6 0xe73a7d0efb9b311d      0t0  TCP 127.0.0.1:62238->127.0.0.1:62243 (ESTABLISHED)
...
```

### 2.5 堆直方图

```bash
jmap -histo:live 88219 2>&1 | head -40
```

输出（节选）：

```
 num     #instances         #bytes  class name (module)
-------------------------------------------------------
   1:         51476        3242448  [B (java.base@11.0.25)
   2:         10642        1357280  java.lang.Class (java.base@11.0.25)
   3:         48936        1174464  java.lang.String (java.base@11.0.25)
   4:         11291         993608  java.lang.reflect.Method (java.base@11.0.25)
   5:         29378         940096  java.util.concurrent.ConcurrentHashMap$Node (java.base@11.0.25)
   9:         15727         377448  net.sf.cglib.core.Signature
  14:          7832         250624  net.sf.cglib.proxy.MethodProxy
  15:          7832         250624  net.sf.cglib.proxy.MethodProxy$CreateInfo
```

说明：已经出现大量 `java.lang.Class`、`java.lang.reflect.Method` 以及 CGLIB 相关对象。

### 2.6 线程快照（节选）

```bash
jstack -l 88219 2>&1 | head -100
```

输出显示 Tomcat 线程池、GC 线程、Reference Handler 等处于等待/运行状态，未出现业务线程正在计算，但类加载相关基础设施仍在。

---

## 3. 日志与 HTTP 探测

### 3.1 日志目录

```bash
ls -la /Users/yzq/code/claude-projects/logs/
```

输出：

```
-rw-r--r--@  1 yzq  staff  1506969  6 12 17:02 gc-gc-overhead.log
-rw-r--r--@  1 yzq  staff    43865  6 12 14:12 gc-heap.log
-rw-r--r--@  1 yzq  staff    64023  6 12 19:29 gc-metaspace.log
```

### 3.2 当前进程 GC 日志（gc-metaspace.log）尾部

```bash
tail -80 /Users/yzq/code/claude-projects/logs/gc-metaspace.log
```

关键输出：

```
[2026-06-12T19:30:03.677+0800][info][gc,start                 ] GC(50) Pause Young (Concurrent Start) (Metadata GC Threshold)
...
[2026-06-12T19:30:03.734+0800][info][gc,metaspace,freelist,oom] Metaspace (data) allocation failed for size 278
[2026-06-12T19:30:03.734+0800][info][gc,metaspace,freelist,oom] Usage:
[2026-06-12T19:30:03.734+0800][info][gc,metaspace,freelist,oom]   Non-class:     55.88 MB capacity,    55.04 MB ( 99%) used,   676.59 KB (  1%) free+waste,   179.00 KB ( <1%) overhead.
[2026-06-12T19:30:03.734+0800][info][gc,metaspace,freelist,oom]       Class:      7.05 MB capacity,     6.49 MB ( 92%) used,   488.85 KB (  7%) free+waste,    83.50 KB ( <1%) overhead.
[2026-06-12T19:30:03.734+0800][info][gc,metaspace,freelist,oom]        Both:     62.93 MB capacity,    61.54 MB ( 98%) used,     1.14 MB (  2%) free+waste,   262.50 KB ( <1%) overhead.
```

结论：**JVM 已报告 `Metaspace allocation failed`**，即 `OutOfMemoryError: Metaspace`。

### 3.3 应用日志（metaspace.log）尾部

```bash
tail -100 /Users/yzq/code/claude-projects/java-oom-demo/logs/metaspace.log
```

关键输出：

```
2026-06-12 19:24:50.039  WARN 88219 --- [http-nio-8080-exec-3] c.oom.demo.service.MetaspaceOomService   : === 场景3: Metaspace OOM 触发 ===
2026-06-12 19:24:50.041  WARN 88219 --- [http-nio-8080-exec-3] c.oom.demo.service.MetaspaceOomService   : 使用 CGLIB 动态生成大量类, 预期 Metaspace 被打满...
2026-06-12 19:24:51.073  INFO 88219 --- [http-nio-8080-exec-3] c.oom.demo.service.MetaspaceOomService   : 已生成 1000 个类
```

结论：应用自身记录了触发点 —— `MetaspaceOomService` 使用 CGLIB 动态生成了 1000 个类。

### 3.4 HTTP 探测

```bash
curl -s -o /dev/null -w '%{http_code} %{time_total}s\n' http://127.0.0.1:8080/
```

输出：

```
404 0.007442s
```

说明：8080 端口仍在响应，但根路径返回 404（没有对应接口）。

---

## 4. JVM 类加载器与 Metaspace 细节

### 4.1 类加载器统计

```bash
jcmd 88219 VM.classloader_stats 2>&1 | head -50
```

输出（节选）：

```
ClassLoader         Parent              CLD*               Classes   ChunkSz   BlockSz  Type
0x000000080000a0b8  0x0000000000000000  0x00007f8b70f47270       1      6144      3992  jdk.internal.reflect.DelegatingClassLoader
0x000000080000a0b8  0x0000000000000000  0x00007f8b73490250       1      6144      3936  jdk.internal.reflect.DelegatingClassLoader
...（大量 DelegatingClassLoader，每个只加载 1 个类）
```

### 4.2 Metaspace 详细使用情况

```bash
jcmd 88219 VM.metaspace 2>&1 | head -60
```

关键输出：

```
Total Usage ( 1170 loaders):

  Non-Class: 2912 chunks,     55.99 MB capacity,    55.12 MB ( 98%) used
      Class: 1360 chunks,      7.08 MB capacity,     6.51 MB ( 92%) used
       Both: 4272 chunks,     63.07 MB capacity,    61.62 MB ( 98%) used

Virtual space:
  Non-class space:       58.00 MB reserved,      56.75 MB ( 98%) committed
      Class space:       56.00 MB reserved,       7.25 MB ( 13%) committed
             Both:      114.00 MB reserved,      64.00 MB ( 56%) committed

MaxMetaspaceSize: 64.00 MB
```

结论：**1170 个 classloader**，Metaspace 已经用满 64 MB 上限。

### 4.3 类直方图（jcmd）

```bash
jcmd 88219 GC.class_histogram 2>&1 | head -50
```

输出（节选）：

```
   1:         51244        3294976  [B
   2:         10640        1357056  java.lang.Class
   3:         48682        1168368  java.lang.String
   4:         11283         992904  java.lang.reflect.Method
   9:         15727         377448  net.sf.cglib.core.Signature
  14:          7832         250624  net.sf.cglib.proxy.MethodProxy
  15:          7832         250624  net.sf.cglib.proxy.MethodProxy$CreateInfo
```

### 4.4 类层次结构

```bash
jcmd 88219 VM.class_hierarchy 2>&1 | head -60
```

输出（节选）：

```
|--net.sf.cglib.empty.Object$$EnhancerByCGLIB$$4399f864_1228/0x00007f8b6df30ef0
|--net.sf.cglib.empty.Object$$EnhancerByCGLIB$$4399f864_389/0x00007f8b6df30ef0
|--net.sf.cglib.empty.Object$$EnhancerByCGLIB$$4399f864_1347/0x00007f8b6df30ef0
|--net.sf.cglib.empty.Object$$EnhancerByCGLIB$$4399f864_25/0x00007f8b6df30ef0
|--net.sf.cglib.empty.Object$$EnhancerByCGLIB$$4399f864_509/0x00007f8b6df30ef0
...（大量 CGLIB 增强类）
```

### 4.5 已加载类计数

```bash
jcmd 88219 PerfCounter.print 2>&1 | grep -E 'java.cls.loadedClasses|sun.gc.metaspace.capacity'
```

输出：

```
java.cls.loadedClasses=10195
sun.gc.metaspace.capacity=67108864
```

说明：已加载 10195 个类，Metaspace 容量恰好为 64 MB。

---

## 5. Heap Dump 离线分析

### 5.1 发现 dump 文件

```bash
ls -lh /Users/yzq/code/claude-projects/dumps/
```

输出：

```
-rw-------@  1 yzq  staff    30M  6 12 19:24 metaspace-oom.hprof
-rw-------@  1 yzq  staff    80M  6 12 16:33 gc-overhead-oom.hprof
-rw-------@  1 yzq  staff    80M  6 12 12:32 heap-oom.hprof
```

选择与当前进程对应的 `metaspace-oom.hprof` 进行分析。

### 5.2 启动 jhat

```bash
jhat -J-Xmx2G -port 7500 /Users/yzq/code/claude-projects/dumps/metaspace-oom.hprof
```

jhat 输出：

```
Dump file created Fri Jun 12 19:24:52 CST 2026
Snapshot read, resolving...
Resolving 349415 objects...
Started HTTP server on port 7500
Server is ready.
```

### 5.3 OQL 统计

#### 5.3.1 Class 对象总数

```bash
curl -s 'http://127.0.0.1:7500/oql/?query=select%20c%20from%20java.lang.Class%20c' | grep -c '<tr><td>'
```

结果：**10618**

#### 5.3.2 CGLIB 增强类数量

```bash
curl -s 'http://127.0.0.1:7500/oql/?query=select%20c%20from%20java.lang.Class%20c%20where%20c.name.toString%28%29.indexOf%28%22EnhancerByCGLIB%22%29%20%3E%3D%200' | grep -c '<tr><td>'
```

结果：**1959**

#### 5.3.3 反射代理类加载器数量

```bash
curl -s 'http://127.0.0.1:7500/oql/?query=select%20cl%20from%20instanceof%20jdk.internal.reflect.DelegatingClassLoader%20cl' | grep -c '<tr><td>'
```

结果：**101**

#### 5.3.4 所有类加载器数量

```bash
curl -s 'http://127.0.0.1:7500/oql/?query=select%20cl%20from%20instanceof%20java.lang.ClassLoader%20cl' | grep -c '<tr><td>'
```

结果：**110**

### 5.4 关键业务对象引用链

查询 `MetaspaceOomService` 实例：

```bash
curl -s 'http://127.0.0.1:7500/oql/?query=select%20s%20from%20com.oom.demo.service.MetaspaceOomService%20s'
```

得到对象地址 `com.oom.demo.service.MetaspaceOomService@0x7f06809f8`，访问其详情页：

```bash
curl -s 'http://127.0.0.1:7500/object/0x7f06809f8' | head -40
```

关键输出：

```html
<h1>instance of com.oom.demo.service.MetaspaceOomService@0x7f06809f8 <small>(16 bytes)</small></h1>
...
<a href="../object/0x7f06809a8">com.oom.demo.controller.OomController@0x7f06809a8 (88 bytes)</a>
 : field metaspaceOomService<br>
```

结论：**OomController 持有 MetaspaceOomService**，通过 HTTP 请求触发。

### 5.5 CGLIB 增强类详情

查看其中一个 CGLIB 类 `net.sf.cglib.empty.Object$$EnhancerByCGLIB$$4399f864_1473`：

```bash
curl -s 'http://127.0.0.1:7500/class/0x7f0c7f648' | head -60
```

关键输出：

```html
<h1>class net.sf.cglib.empty.Object$$EnhancerByCGLIB$$4399f864_1473</h1>
<h3>ClassLoader:</h3>
<a href="../object/0x7f0000000">org.springframework.boot.loader.LaunchedURLClassLoader@0x7f0000000</a>
...
CGLIB$clone$3$Proxy (L) : net.sf.cglib.proxy.MethodProxy@0x7f0aff5d0
CGLIB$hashCode$2$Method (L) : java.lang.reflect.Method@0x7f09f44c8
...
```

结论：每个 CGLIB 类由应用类加载器加载，并持有静态 `MethodProxy` / `Method` 引用，导致这些类无法被卸载。

### 5.6 停止 jhat

```bash
kill $(cat /tmp/jhat.pid)
```

---

## 6. 最终结论

| 项目 | 结论 |
|---|---|
| **是否存在问题** | 是，服务已发生 Metaspace OOM。 |
| **问题类型** | `java.lang.OutOfMemoryError: Metaspace`，即 JVM 元空间耗尽。 |
| **根本原因** | `com.oom.demo.service.MetaspaceOomService` 通过 CGLIB 不断动态生成新的 Enhancer 代理类，且未做复用/缓存；同时伴随大量反射生成的 `DelegatingClassLoader`。 |
| **触发条件** | JVM 启动参数 `-XX:MaxMetaspaceSize=64m` 过小，无法容纳持续生成的类元数据。 |
| **具体位置** | `com.oom.demo.controller.OomController` → `com.oom.demo.service.MetaspaceOomService`（由 Tomcat `http-nio-8080-exec-3` 线程处理 HTTP 请求时触发）。 |
| **进程状态** | PID 88219 尚未退出，8080 仍可响应，但 Metaspace 已触顶，任何新类加载都会失败。 |

---

## 7. 建议的下一步（仅作记录，未实施）

1. 调整 JVM 参数：临时增大 `-XX:MaxMetaspaceSize`（治标不治本）。
2. 修复代码：在 `MetaspaceOomService` 中避免每次请求都生成新的 CGLIB Enhancer 类，改为复用 Enhancer 或缓存生成的 Class。
3. 增加监控：在 Metaspace 使用率、类加载数量上配置告警。

---

*排查全程未阅读服务源码，仅通过进程工具、JVM 工具、GC/应用日志和 heap dump 完成。*