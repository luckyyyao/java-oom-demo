package com.oom.demo.controller;

import com.oom.demo.model.OomScenario;
import com.oom.demo.service.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.*;

@RestController
@RequestMapping("/api/oom")
public class OomController {

    private static final Logger log = LoggerFactory.getLogger(OomController.class);

    private final HeapOomService heapOomService;
    private final GcOverheadOomService gcOverheadOomService;
    private final MetaspaceOomService metaspaceOomService;
    private final DirectBufferOomService directBufferOomService;
    private final ThreadOomService threadOomService;
    private final ArraySizeOomService arraySizeOomService;
    private final StackOverflowService stackOverflowService;
    private final ConstantPoolOomService constantPoolOomService;

    private final List<OomScenario> scenarios;

    public OomController(HeapOomService heapOomService,
                         GcOverheadOomService gcOverheadOomService,
                         MetaspaceOomService metaspaceOomService,
                         DirectBufferOomService directBufferOomService,
                         ThreadOomService threadOomService,
                         ArraySizeOomService arraySizeOomService,
                         StackOverflowService stackOverflowService,
                         ConstantPoolOomService constantPoolOomService) {
        this.heapOomService = heapOomService;
        this.gcOverheadOomService = gcOverheadOomService;
        this.metaspaceOomService = metaspaceOomService;
        this.directBufferOomService = directBufferOomService;
        this.threadOomService = threadOomService;
        this.arraySizeOomService = arraySizeOomService;
        this.stackOverflowService = stackOverflowService;
        this.constantPoolOomService = constantPoolOomService;

        this.scenarios = Arrays.asList(
            new OomScenario(
                "Java Heap Space",
                "java.lang.OutOfMemoryError: Java heap space",
                "静态集合持有对象引用，堆内存被填满",
                "-Xmx128m -Xms128m -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=./dumps/heap-oom.hprof",
                "最常见的 OOM 类型。HashMap/ArrayList 等集合类无限增长，GC Root 可达无法回收。排查用 MAT 的 Leak Suspects Report。",
                "/api/oom/heap"
            ),
            new OomScenario(
                "GC Overhead Limit Exceeded",
                "java.lang.OutOfMemoryError: GC overhead limit exceeded",
                "GC 耗时超过 98% 总时间，但仅回收不到 2% 堆空间",
                "-Xmx64m -Xms64m -XX:+HeapDumpOnOutOfMemoryError",
                "GC 频繁运行但几乎无效。通常因堆太小或对象分配速率过高。先用 jstat 观察 GC 频率和 FGC 次数。",
                "/api/oom/gc-overhead"
            ),
            new OomScenario(
                "Metaspace",
                "java.lang.OutOfMemoryError: Metaspace",
                "类元数据区溢出，通常由 CGLIB/动态代理/反射大量生成类导致",
                "-XX:MaxMetaspaceSize=64m -XX:MetaspaceSize=64m",
                "动态生成大量类时触发。jstat -gc 看 MU/MC 列，排查 ClassLoader 数量和类加载数。",
                "/api/oom/metaspace"
            ),
            new OomScenario(
                "Direct Buffer Memory",
                "java.lang.OutOfMemoryError: Direct buffer memory",
                "堆外直接内存溢出，DirectByteBuffer 未释放",
                "-XX:MaxDirectMemorySize=64m -XX:+HeapDumpOnOutOfMemoryError",
                "注意: heap dump 不包含 DirectBuffer 实际数据。需 jcmd VM.native_memory 排查。",
                "/api/oom/direct-buffer"
            ),
            new OomScenario(
                "Unable to Create New Native Thread",
                "java.lang.OutOfMemoryError: unable to create new native thread",
                "线程数超过操作系统限制",
                "无特殊 JVM 参数; Linux 查 ulimit -u 和 /etc/security/limits.conf nproc 配置",
                "线程泄漏或线程池未限制大小。用 jstack 统计线程数和状态分布。macOS 体验可能与 Linux 有差异。",
                "/api/oom/thread"
            ),
            new OomScenario(
                "Requested Array Size Exceeds VM Limit",
                "java.lang.OutOfMemoryError: Requested array size exceeds VM limit",
                "尝试分配超过 JVM 允许的最大数组（接近 Integer.MAX_VALUE）",
                "-Xmx256m",
                "常见于分页参数未校验导致计算溢出。堆栈直接指向分配位置。",
                "/api/oom/array"
            ),
            new OomScenario(
                "StackOverflowError",
                "java.lang.StackOverflowError",
                "无限递归调用导致单个线程的栈空间耗尽",
                "-Xss256k",
                "非 OOM 但同属内存异常。常见于递归未设置终止条件、循环依赖序列化等。排查需检查递归深度和栈帧大小。",
                "/api/oom/stack-overflow"
            ),
            new OomScenario(
                "Runtime Constant Pool",
                "java.lang.OutOfMemoryError: PermGen space (JDK 1.6)",
                "String.intern() 不断向运行时常量池添加字符串",
                "-XX:PermSize=10M -XX:MaxPermSize=10M (JDK 1.6)",
                "JDK 1.6 常量池在 PermGen，会报 PermGen OOM。JDK 1.7+ 常量池移到堆中，此场景用于观察'去永久代'的影响。",
                "/api/oom/constant-pool"
            )
        );
    }

    @GetMapping("/info")
    public Map<String, Object> info() {
        List<Map<String, String>> list = new ArrayList<>();
        for (OomScenario s : scenarios) {
            Map<String, String> item = new LinkedHashMap<>();
            item.put("name", s.getName());
            item.put("type", s.getType());
            item.put("endpoint", s.getEndpoint());
            item.put("jvmArgs", s.getJvmArgs());
            item.put("description", s.getDescription());
            list.add(item);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("project", "Java OOM Demo");
        result.put("totalScenarios", list.size());
        result.put("scenarios", list);
        result.put("note", "每个 OOM 场景需要不同的 JVM 参数启动，请参考 scripts/ 目录下的启动脚本");
        return result;
    }

    @GetMapping("/heap")
    public String heap() {
        heapOomService.trigger();
        return "如果看到这行, OOM 未发生";
    }

    @GetMapping("/gc-overhead")
    public String gcOverhead() {
        gcOverheadOomService.trigger();
        return "如果看到这行, OOM 未发生";
    }

    @GetMapping("/metaspace")
    public String metaspace() {
        metaspaceOomService.trigger();
        return "如果看到这行, OOM 未发生";
    }

    @GetMapping("/direct-buffer")
    public String directBuffer() {
        directBufferOomService.trigger();
        return "如果看到这行, OOM 未发生";
    }

    @GetMapping("/thread")
    public String thread() {
        log.warn("即将开始创建大量线程, 可能导致系统响应变慢。当前已创建线程数: {}",
                threadOomService.getThreadCount());
        threadOomService.trigger();
        return "如果看到这行, OOM 未发生";
    }

    @GetMapping("/array")
    public String arraySize(@RequestParam(defaultValue = "0") int mode,
                            @RequestParam(defaultValue = "0") int pageNum,
                            @RequestParam(defaultValue = "0") int pageSize) {
        if (mode == 1) {
            // 模拟分页参数溢出
            arraySizeOomService.triggerByOverflow(
                    pageNum > 0 ? pageNum : 1_000_000,
                    pageSize > 0 ? pageSize : 1_000_000
            );
        } else {
            // 默认：超大数组
            arraySizeOomService.triggerByHugeSize();
        }
        return "如果看到这行, OOM 未发生";
    }

    @GetMapping("/stack-overflow")
    public String stackOverflow() {
        stackOverflowService.trigger();
        return "如果看到这行, StackOverflowError 未发生";
    }

    @GetMapping("/constant-pool")
    public String constantPool() {
        constantPoolOomService.trigger();
        return "如果看到这行, OOM 未发生";
    }
}
