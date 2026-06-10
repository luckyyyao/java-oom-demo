package com.oom.demo.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * 场景4: Direct Buffer Memory OOM.
 *
 * DirectByteBuffer 分配在堆外内存，不受 -Xmx 限制，受 -XX:MaxDirectMemorySize 限制。
 * 堆 dump 分析无法看到 direct buffer 的内容，需用 jcmd VM.native_memory 排查。
 * Linux 上还可结合 pmap、/proc/<pid>/smaps 观察进程 RSS 增长。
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
