# Java OOM Demo

通过 Spring Boot Web 服务模拟 6 种生产环境常见 OOM 问题，用于学习 JVM 内存排查。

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
