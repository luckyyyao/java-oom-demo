package com.oom.demo.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * VM Args: -Xmx256m
 *
 * 场景6: Requested Array Size Exceeds VM Limit OOM.
 *
 * 尝试分配超大数组，超过 JVM 允许的最大数组大小。
 * JVM 中数组最大长度 ≈ Integer.MAX_VALUE - 2 (具体值因 JVM 实现而异)。
 *
 * 两种触发方式：
 * 1. 直接分配超过 JVM 限制的超大数组（如 new int[Integer.MAX_VALUE - 2]）。
 *    此时 JVM 会抛出：java.lang.OutOfMemoryError: Requested array size exceeds VM limit
 * 2. 分页参数计算溢出：pageNum * pageSize 的结果超过 Integer.MAX_VALUE，
 *    转换为 int 时溢出为负数，或结果本身过大导致无法分配。
 *
 * 生产环境常见于：
 * - 分页查询接口未校验 pageNum 和 pageSize 参数
 * - 用户传入极大值（如 pageSize=1000000），后端直接用于创建数组
 * - 批量处理时计算批次大小未做溢出检查
 *
 * 排查思路：
 * - 堆栈直接指向数组分配位置，很容易定位问题代码。
 * - 检查是否有分页参数、批次大小等用户可控的数组长度参数。
 * - 在创建数组前添加校验：if (size > MAX_ARRAY_SIZE || size < 0) throw new IllegalArgumentException(...)
 */
@Service
public class ArraySizeOomService {

    private static final Logger log = LoggerFactory.getLogger(ArraySizeOomService.class);

    /**
     * 方式1: 直接尝试分配超过 Integer.MAX_VALUE 的 int 数组
     */
    public void triggerByHugeSize() {
        log.warn("=== 场景6: Requested Array Size Exceeds VM Limit 触发 ===");
        log.warn("尝试分配超大数组 (Integer.MAX_VALUE - 2)...");

        try {
            int[] huge = new int[Integer.MAX_VALUE - 2];
            log.info("分配成功, 长度: {}", huge.length);
        } catch (OutOfMemoryError e) {
            log.error(">>> OOM 发生! 错误类型: {}", e.toString());
            log.error(">>> 尝试分配的数组大小: int[{}]", Integer.MAX_VALUE - 2);
            throw e;
        }
    }

    /**
     * 方式2: 模拟分页参数导致的数组大小计算异常
     */
    public void triggerByOverflow(int pageNum, int pageSize) {
        log.warn("=== 场景6: 模拟分页参数溢出 ===");
        log.warn("pageNum={}, pageSize={}", pageNum, pageSize);

        // 模拟没有做溢出校验的场景
        long calculatedSize = (long) pageNum * pageSize;
        log.info("计算出的数组大小: {}", calculatedSize);

        try {
            if (calculatedSize > Integer.MAX_VALUE) {
                log.error("计算值已超过 Integer.MAX_VALUE, 仍尝试转换...");
            }
            int[] result = new int[(int) calculatedSize];
            log.info("分配成功, 长度: {}", result.length);
        } catch (OutOfMemoryError e) {
            log.error(">>> OOM 发生! 错误类型: {}", e.toString());
            log.error(">>> 根因: pageNum({}) * pageSize({}) = {} 溢出或过大",
                    pageNum, pageSize, calculatedSize);
            throw e;
        }
    }
}
