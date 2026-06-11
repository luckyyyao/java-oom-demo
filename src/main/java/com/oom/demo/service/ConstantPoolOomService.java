package com.oom.demo.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 场景8: Runtime Constant Pool OOM.
 *
 * 通过 String.intern() 不断向运行时常量池添加字符串，导致常量池溢出。
 *
 * 运行时常量池是方法区（JDK 1.6 及之前为 PermGen，JDK 1.7+ 为堆的一部分）的一部分，
 * 用于存储编译期生成的各种字面量和符号引用。
 *
 * String.intern() 方法说明：
 * - 如果字符串常量池中已经包含一个等于此 String 对象的字符串，则返回池中这个字符串的引用。
 * - 否则，将此 String 对象添加到常量池中，并返回此 String 对象的引用。
 *
 * JDK 版本差异（重点）：
 * - JDK 1.6 及之前：常量池分配在永久代（PermGen）内，可通过 -XX:PermSize 和 -XX:MaxPermSize
 *   限制方法区大小，从而间接限制常量池容量。运行此代码会抛出：
 *     java.lang.OutOfMemoryError: PermGen space
 * - JDK 1.7 及之后：字符串常量池被移到 Java 堆中，intern() 的字符串由堆管理。
 *   因此限制 PermSize 不再对 String.intern() 生效，此场景在 JDK 1.7+ 中不会触发 OOM。
 *   但 List 持有引用会阻止 GC，在堆受限时仍可能触发 heap OOM。
 *
 * 本场景主要用于观察和验证"去永久代"（JDK 1.7+）对程序行为的影响。
 *
 * 生产环境相关：
 * - 大量调用 String.intern() 缓存字符串（如用户 ID、IP 地址）时，
 *   在 JDK 1.7+ 中这些字符串存储在堆中，可能增加 GC 压力。
 * - 在 JDK 1.6 中则可能直接触发 PermGen OOM。
 *
 * 参考: https://github.com/hedeejay/JavaOOMDemo
 */
@Service
public class ConstantPoolOomService {

    private static final Logger log = LoggerFactory.getLogger(ConstantPoolOomService.class);

    /**
     * 触发运行时常量池溢出。
     *
     * 使用 List 保持着常量池引用，避免 Full GC 回收常量池行为。
     * 在 JDK 1.6 中，-XX:PermSize=10M -XX:MaxPermSize=10M 足以触发 OOM。
     */
    public void trigger() {
        log.warn("=== 场景8: Runtime Constant Pool OOM 触发 ===");
        log.warn("通过 String.intern() 不断向常量池添加字符串...");
        log.warn("JDK 版本差异:");
        log.warn("  - JDK 1.6: 常量池在 PermGen，会报 PermGen space OOM");
        log.warn("  - JDK 1.7+: 常量池在堆中，此场景主要观察'去永久代'的影响");

        // 使用 List 保持着常量池引用，避免 Full GC 回收
        List<String> list = new ArrayList<>();
        int i = 0;
        try {
            while (true) {
                list.add(String.valueOf(i++).intern());
                if (i % 100000 == 0) {
                    log.info("已添加 {} 个 intern 字符串到常量池", i);
                }
            }
        } catch (OutOfMemoryError e) {
            log.error(">>> OOM 发生! 错误类型: {}", e.toString());
            log.error(">>> 已添加字符串数: {}", i);
            throw e;
        }
    }
}