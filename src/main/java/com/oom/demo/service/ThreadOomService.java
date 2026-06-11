package com.oom.demo.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * VM Args: -Xss256k (减小单个线程栈大小，加速触发)
 *
 * 场景5: Unable to Create New Native Thread OOM.
 *
 * 通过无限创建线程，耗尽操作系统可分配的线程资源，最终无法创建新线程。
 *
 * 关键原理：
 * - 每个 Java 线程对应一个 OS 线程，需要分配线程栈空间（由 -Xss 控制，默认约 1MB）。
 * - 线程数受限于：
 *   1. 进程虚拟内存空间（32位系统约 4GB，64位系统极大）
 *   2. 操作系统参数：Linux 上 ulimit -u（用户最大进程数）和 /proc/sys/kernel/threads-max
 *   3. 系统可用内存（每个线程栈需要物理内存支持）
 *
 * 与 StackOverflowError（场景7）的关键区别：
 * - StackOverflowError: 单个线程的栈空间耗尽（递归过深）。
 * - Native Thread OOM: 创建过多线程，操作系统资源耗尽。
 *   有趣的是：为每个线程分配的栈内存越大（-Xss），反而越容易产生 Native Thread OOM。
 *   如果没有这方面的处理经验，这种通过"减少内存"的手段来解决内存溢出的方式会比较难以想到。
 *
 * Linux 生产环境排查：
 * - 用户级限制: ulimit -u (nproc in /etc/security/limits.conf)
 * - 系统级限制: /proc/sys/kernel/threads-max
 * - 常见根因: 线程池未限制大小、每个请求创建新线程
 *
 * macOS 注意：线程限制机制与 Linux 有差异，可能体验不完全一致。
 *
 * 修复思路：
 * - 使用有界线程池（Executors.newFixedThreadPool）替代无限制创建
 * - 检查是否存在线程泄漏（线程未正确结束）
 * - 必要时通过减少最大堆和减少栈容量来换取更多的线程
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
