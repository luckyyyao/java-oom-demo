package com.oom.demo.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * VM Args: -XX:MaxDirectMemorySize=64m -XX:+HeapDumpOnOutOfMemoryError
 *
 * 场景4: Direct Buffer Memory OOM.
 *
 * DirectByteBuffer 分配在堆外内存（Native Memory），不受 -Xmx 堆大小限制，
 * 而是受 -XX:MaxDirectMemorySize 参数限制（默认约等于 -Xmx）。
 *
 * 与 Heap OOM 的关键区别：
 * - Heap OOM: java.lang.OutOfMemoryError: Java heap space，对象是堆内分配的。
 * - Direct Buffer OOM: java.lang.OutOfMemoryError: Direct buffer memory，对象是堆外分配的。
 *
 * 排查难点：
 * - 堆 dump（.hprof）分析无法看到 DirectByteBuffer 的实际数据，因为数据在堆外。
 * - 需使用 jcmd <pid> VM.native_memory summary 查看 Native Memory 使用情况。
 * - Linux 上还可结合 pmap、/proc/<pid>/smaps 观察进程 RSS 增长。
 *
 * 生产环境常见于：
 * - NIO（Netty、MINA 等）中大量分配 DirectByteBuffer 但未及时释放
 * - 使用堆外缓存（如 Ehcache Off-Heap）时未限制大小
 * - 使用了 JNI 或 JNA 分配 Native Memory 后未释放
 *
 * 修复思路：
 * - 限制 -XX:MaxDirectMemorySize
 * - 确保 DirectByteBuffer 使用完毕后调用 cleaner.clean() 或等待 GC 回收
 * - 使用池化技术（如 Netty 的 ByteBuf Pool）复用缓冲区
 */
@Service
public class DirectBufferOomService {

    private static final Logger log = LoggerFactory.getLogger(DirectBufferOomService.class);

    /** 持有 DirectByteBuffer 引用，防止被 GC */
    private static final List<ByteBuffer> BUFFER_LIST = new ArrayList<>();

    public void trigger() {
        log.warn("=== 场景4: Direct Buffer Memory OOM 触发 ===");
        log.warn("不断分配 1MB DirectByteBuffer 且不释放...");

        int count = 0;
        try {
            while (true) {
                ByteBuffer buffer = ByteBuffer.allocateDirect(1024 * 1024); // 1MB
                BUFFER_LIST.add(buffer);
                count++;
                if (count % 10 == 0) {
                    log.info("已分配 {} MB Direct Memory", count);
                }
            }
        } catch (OutOfMemoryError e) {
            log.error(">>> OOM 发生! 错误类型: {}", e.toString());
            log.error(">>> 已分配 {} MB Direct Memory", count);
            log.error(">>> 注意: heap dump 看不到 DirectByteBuffer 的实际数据，");
            log.error(">>> 需用 jcmd <pid> VM.native_memory detail 排查");
            throw e;
        }
    }
}
