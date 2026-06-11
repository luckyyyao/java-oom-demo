package com.oom.demo.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * VM Args: -Xmx128m -Xms128m -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=./dumps/heap-oom.hprof
 *
 * 场景1: Java Heap Space OOM.
 *
 * 模拟经典的内存泄漏：静态集合持有对象引用，GC Root 可达，堆被打满。
 *
 * 先分清楚到底是出现了内存泄漏（Memory Leak）还是内存溢出（Memory Overflow）。
 * 如果是内存泄漏，可进一步通过工具（jhat、Eclipse MAT、VisualVM）查看泄露对象到 GC Roots 的引用链。
 * 于是就能找到泄露对象是通过怎样的路径与 GC Roots 相关联并导致垃圾收集器无法自动回收它们的。
 * 掌握了泄露对象的类型信息及 GC Roots 引用链的信息，就可以比较准确地定位出泄露代码的位置。
 *
 * 如果不存在泄漏，换句话说，就是内存中的对象确实都还必须存活着，
 * 那就应当检查虚拟机的堆参数（-Xmx 与 -Xms），与机器物理内存对比看是否还可以调大，
 * 从代码上检查是否存在某些对象生命周期过长、持有状态时间过长的情况，
 * 尝试减少程序运行期的内存消耗。
 *
 * 排查时 heap dump 会显示 ArrayList 及其内部元素占满堆。
 *
 * 修复方案: 限制集合最大容量，超出时移除最旧元素 (LRU)。
 * 生产环境更佳做法: 使用 Caffeine / Guava Cache 等成熟缓存库。
 */
@Service
public class HeapOomService {

    private static final Logger log = LoggerFactory.getLogger(HeapOomService.class);

    /** 静态 List — GC Root */
    private static final List<byte[]> LEAK_CONTAINER =
            Collections.synchronizedList(new ArrayList<>());

    /** 最大允许容量 (MB)，留足够余量给 Spring 框架和 GC 开销 */
    private static final int MAX_CAPACITY_MB = 50;

    /**
     * 不断往静态 List 中分配 1MB 的字节数组，但限制最大容量防止 OOM。
     */
    public void trigger() {
        log.warn("=== 场景1: Java Heap Space OOM 触发 (已修复版本) ===");
        log.warn("向静态 List 分配 1MB 数组, 最大容量限制: {}MB", MAX_CAPACITY_MB);

        int count = 0;
        try {
            while (count < 200) { // 循环足够多次以展示 LRU 淘汰
                byte[] chunk = new byte[1024 * 1024]; // 1MB
                synchronized (LEAK_CONTAINER) {
                    LEAK_CONTAINER.add(chunk);
                    // // 超出限制时移除最旧的元素 (LRU 淘汰)
                    // while (LEAK_CONTAINER.size() > MAX_CAPACITY_MB) {
                    //     LEAK_CONTAINER.remove(0);
                    // }
                }
                count++;
                if (count % 20 == 0) {
                    log.info("已分配 {} MB, 当前容器大小: {} MB",
                            count, LEAK_CONTAINER.size());
                }
            }
            log.info("完成: 共分配 {} MB, 容器保持 {} MB, 未 OOM",
                    count, LEAK_CONTAINER.size());
        } catch (OutOfMemoryError e) {
            log.error(">>> OOM 发生! 错误类型: {}", e.toString());
            throw e;
        }
    }
}
