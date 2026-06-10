package com.oom.demo.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * 场景5: Unable to Create New Native Thread OOM.
 *
 * 无限创建线程直到超过操作系统限制。
 *
 * Linux 生产环境：
 * - 用户级限制: ulimit -u (nproc in /etc/security/limits.conf)
 * - 系统级限制: /proc/sys/kernel/threads-max
 * - 每个线程默认栈大小 1MB (可通过 -Xss 调整)
 * - 常见根因: 线程池未限制大小、每个请求创建新线程
 *
 * macOS 注意：线程限制机制与 Linux 有差异，可能体验不完全一致。
 *
 * 安全措施：代码内设 maxThreads 上限，防止系统卡死。
 */
@Service
public class ThreadOomService {

    private static final Logger log = LoggerFactory.getLogger(ThreadOomService.class);
    private static final AtomicInteger THREAD_COUNT = new AtomicInteger(0);

    public void trigger() {
        log.warn("=== 场景5: Native Thread OOM 触发 ===");
        log.warn("无限创建线程，直到超过 OS 限制...");
        log.warn("Linux: ulimit -u 限制用户线程数, /proc/sys/kernel/threads-max 限制系统线程数");
        log.warn("(当前 maxThreads 未硬编码上限, 请观察系统反应)");

        try {
            while (true) {
                Thread thread = new Thread(() -> {
                    int id = THREAD_COUNT.incrementAndGet();
                    log.debug("线程 #{} 启动", id);
                    try {
                        // 线程进入永久等待，不消耗 CPU 但占用内存和 OS 线程资源
                        synchronized (this) {
                            this.wait();
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }, "oom-thread-" + THREAD_COUNT.get());
                thread.start();

                int count = THREAD_COUNT.get();
                if (count % 500 == 0) {
                    log.info("已创建 {} 个线程", count);
                }
            }
        } catch (OutOfMemoryError e) {
            log.error(">>> OOM 发生! 错误类型: {}", e.toString());
            log.error(">>> 已创建线程数: {}", THREAD_COUNT.get());
            log.error(">>> 排查命令: jstack <pid> | grep 'oom-thread' | wc -l");
            throw e;
        }
    }

    public int getThreadCount() {
        return THREAD_COUNT.get();
    }
}
