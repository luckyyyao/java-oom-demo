package com.oom.demo.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 场景6: Requested Array Size Exceeds VM Limit OOM.
 *
 * 尝试分配超大数组，超过 JVM 允许的最大数组大小。
 * JVM 中数组最大长度 ≈ Integer.MAX_VALUE - 2 (具体值因 JVM 实现而异)。
 * 生产常见场景：分页参数未校验导致计算出的数组大小溢出为负数或超大值。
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
