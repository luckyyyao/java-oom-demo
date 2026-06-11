package com.oom.demo.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 场景7: StackOverflowError.
 *
 * 通过无限递归调用，耗尽单个线程的栈空间，抛出 StackOverflowError。
 *
 * 与 OOM 的区别：
 * - StackOverflowError 发生在单个线程的栈空间不足时，通常由过深的递归调用或过大的栈帧导致。
 * - OOM (unable to create new native thread) 则是创建过多线程，耗尽了操作系统分配线程的资源。
 *
 * 在单个线程下，无论是由于栈帧太大还是虚拟机栈容量太小，当内存无法分配的时候，
 * 虚拟机抛出的都是 StackOverflowError 异常。
 *
 * 如果测试时不限于单线程，通过不断地建立线程的方式可以产生 OOM，
 * 但这样产生的 OOM 与栈空间是否足够大并不存在直接联系。
 * 事实上，为每个线程的栈分配的内存越大，反而越容易产生 OOM。
 *
 * 生产环境中常见的递归场景：
 * - 未设置终止条件的递归算法（如树遍历、DFS）
 * - 循环依赖的对象序列化（如 JSON 序列化双向引用）
 * - Spring 等框架中的循环依赖初始化
 *
 * 修复思路：
 * - 检查递归终止条件
 * - 改用迭代实现
 * - 增加栈容量（-Xss）只是临时缓解，需从根本上消除无限递归
 *
 * 参考: https://github.com/hedeejay/JavaOOMDemo
 */
@Service
public class StackOverflowService {

    private static final Logger log = LoggerFactory.getLogger(StackOverflowService.class);

    /** 递归深度计数器 */
    private int stackLength = 1;

    /**
     * 触发栈溢出：无限递归调用自身，直到栈空间耗尽。
     *
     * 每次递归调用会在栈上压入一个栈帧（包含局部变量、返回地址等），
     * 当栈深度超过 JVM 限制（由 -Xss 参数控制）时抛出 StackOverflowError。
     */
    public void trigger() {
        log.warn("=== 场景7: StackOverflowError 触发 ===");
        log.warn("通过无限递归耗尽线程栈空间...");
        log.warn("JVM 栈大小由 -Xss 参数控制，默认约 1MB (不同平台有差异)");
        log.warn("注意: StackOverflowError 不是 OOM，但同属内存异常");

        try {
            stackLeak();
        } catch (StackOverflowError e) {
            log.error(">>> StackOverflowError 发生! 递归深度: {}", stackLength);
            log.error(">>> 错误信息: {}", e.toString());
            log.error(">>> 排查: 检查递归终止条件，或改用迭代实现");
            throw e;
        }
    }

    /**
     * 递归方法：每次调用 stackLength 自增，然后递归调用自身。
     * 没有终止条件，因此会一直递归直到栈溢出。
     */
    private void stackLeak() {
        stackLength++;
        // 每 10000 层输出一次日志，便于观察递归进度
        if (stackLength % 10000 == 0) {
            log.info("当前递归深度: {}", stackLength);
        }
        stackLeak();
    }
}