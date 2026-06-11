# Java OOM Demo

通过 Spring Boot Web 服务模拟 8 种生产环境常见 JVM 内存问题（含 OOM 和 StackOverflowError），用于学习 JVM 内存排查。

## 环境要求

- JDK 11+
- Maven 3.6+

## 构建

```bash
mvn clean package -DskipTests
```

## OOM 场景速查

| # | 场景 | 端点 | 启动脚本 | 关键 JVM 参数 |
|---|------|------|---------|--------------|
| 1 | Java Heap Space | `/api/oom/heap` | `run-heap-oom.sh` | `-Xmx128m` |
| 2 | GC Overhead Limit | `/api/oom/gc-overhead` | `run-gc-overhead-oom.sh` | `-Xmx64m` |
| 3 | Metaspace | `/api/oom/metaspace` | `run-metaspace-oom.sh` | `-XX:MaxMetaspaceSize=64m` |
| 4 | Direct Buffer Memory | `/api/oom/direct-buffer` | `run-direct-buffer-oom.sh` | `-XX:MaxDirectMemorySize=64m` |
| 5 | Native Thread | `/api/oom/thread` | `run-thread-oom.sh` | `-Xss256k` |
| 6 | Array Size Exceeds Limit | `/api/oom/array` | `run-array-size-oom.sh` | `-Xmx256m` |
| 7 | StackOverflowError | `/api/oom/stack-overflow` | `run-stack-overflow.sh` | `-Xss256k` |
| 8 | Runtime Constant Pool | `/api/oom/constant-pool` | `run-constant-pool.sh` | `-Xmx128m` |

## 使用方式

1. 选一个场景，用对应脚本启动：
   ```bash
   cd scripts
   ./run-heap-oom.sh
   ```

2. 新开终端，启动监控面板：
   ```bash
   cd scripts
   ./monitor.sh
   ```

3. 触发 OOM：
   ```bash
   curl http://localhost:8080/api/oom/heap
   ```

## 排查工具速查

| 步骤 | 命令 |
|------|------|
| 找 PID | `jps -l` |
| 监控 GC | `jstat -gc <pid> 1s` |
| 导出 heap dump | `jmap -dump:live,format=b,file=heap.hprof <pid>` |
| 线程栈 | `jstack <pid>` |
| Native 内存 | `jcmd <pid> VM.native_memory summary` |

## 监控端点

- `GET /api/normal` — 轻量接口，OOM 时观察退化
- `GET /actuator/health` — 健康检查
- `GET /api/oom/info` — 所有场景说明

## Linux vs macOS

本项目以 Linux 生产环境为默认视角设计。JDK 工具 (`jstat`/`jmap`/`jstack`/`jcmd`) 跨平台一致。OS 层面辅助工具差异见 [plan 文档](./docs/..)。

## 参考与致谢

本项目在设计和实现过程中参考了以下优秀开源项目：

- **[hedeejay/JavaOOMDemo](https://github.com/hedeejay/JavaOOMDemo)** — 提供了经典的 JVM 内存问题示例代码和详细的块注释说明，为本项目的场景设计提供了重要参考。其中 **StackOverflowError** 和 **Runtime Constant Pool OOM** 场景直接借鉴了该项目的实现思路，并在此基础上扩展为 Spring Boot Web 服务形式，添加了生产环境排查视角的文档和工具链整合。

- **[AlekseyBykov/diagnostic-lab](https://github.com/AlekseyBykov/diagnostic-lab)** — 提供了基于 `jconsole`、`jvisualvm`、`jcmd`、`jstack` 和 **Eclipse MAT** 的 JVM OOM 排查流程示例。本项目的 **Heap OOM 排查流程**（从实时监控、触发 OOM 到 heap dump 分析）以及工具链的使用方法，借鉴了该项目的实践思路。
