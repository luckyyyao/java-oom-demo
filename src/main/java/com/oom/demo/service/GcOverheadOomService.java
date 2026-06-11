package com.oom.demo.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * VM Args: -Xmx64m -Xms64m -XX:+HeapDumpOnOutOfMemoryError
 *
 * 场景2: GC Overhead Limit Exceeded.
 *
 * 在极小的堆上大量分配短命对象但保留部分引用，让 GC 频繁运行却几乎回收不到内存。
 * JVM 检测到 GC 耗时超过 98% 总时间且回收不到 2% 堆时，抛出此错误。
 *
 * 与场景1（Java Heap Space）的关键区别：
 * - 场景1: 对象都是活着的，堆被真正打满 → Java heap space
 * - 场景2: 对象大量死去但 GC 跑不赢分配速度，或堆太小导致 GC 效率极低 → GC overhead limit exceeded
 *
 * 排查思路：
 * 先用 jstat -gc <pid> 1s 观察 GC 频率。如果 FGC（Full GC）次数持续增加，
 * 但 OU（Old Used）几乎不降，说明 GC 在空转。
 * 此时应检查：
 * 1. 堆参数是否设置过小（-Xmx/-Xms）
 * 2. 代码中是否存在对象分配速率过高的情况
 * 3. 是否存在对象生命周期过长、过早晋升到老年代的问题
 *
 * 如果不存在代码层面的问题，单纯是堆太小，应调大 -Xmx。
 * 如果存在分配速率过高的问题，需要优化代码逻辑，减少临时对象创建。
 */
@Service
public class GcOverheadOomService {

    private static final Logger log = LoggerFactory.getLogger(GcOverheadOomService.class);

    public void trigger() {
        log.warn("=== 场景2: GC Overhead Limit Exceeded 触发 ===");
        log.warn("极小堆(64MB)上高速分配对象, GC 将频繁运行但回收极少...");

        Map<Integer, String> map = new ConcurrentHashMap<>();
        int i = 0;
        try {
            while (true) {
                // 每次分配大量字符串（短命对象）
                String value = String.valueOf(i).repeat(1000);
                // 每隔 100 个保留一个引用，其余变为垃圾
                if (i % 100 == 0) {
                    map.put(i, value);
                }
                i++;
                if (i % 10000 == 0) {
                    log.info("已迭代 {} 次, map 大小: {}", i, map.size());
                }
            }
        } catch (OutOfMemoryError e) {
            log.error(">>> OOM 发生! 错误类型: {}", e.toString());
            log.error(">>> 迭代次数: {}, map 中保留对象数: {}", i, map.size());
            throw e;
        }
    }
}
