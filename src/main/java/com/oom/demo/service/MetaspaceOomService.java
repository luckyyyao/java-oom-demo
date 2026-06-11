package com.oom.demo.service;

import net.sf.cglib.proxy.Enhancer;
import net.sf.cglib.proxy.MethodInterceptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * VM Args: -XX:MaxMetaspaceSize=64m -XX:MetaspaceSize=64m
 *
 * 场景3: Metaspace OOM.
 *
 * 使用 CGLIB 动态生成大量的类，填满 Metaspace（方法区的实现）。
 *
 * JDK 版本差异：
 * - JDK 1.6 及之前：方法区实现在永久代（PermGen）中，使用 -XX:PermSize 和 -XX:MaxPermSize 限制大小。
 *   溢出时抛出：java.lang.OutOfMemoryError: PermGen space
 * - JDK 1.7：开始逐步"去永久代"，字符串常量池移至堆中。
 * - JDK 1.8 及之后：永久代被彻底移除，方法区实现在本地内存的 Metaspace 中，
 *   使用 -XX:MetaspaceSize 和 -XX:MaxMetaspaceSize 限制大小（默认无上限，受限于系统内存）。
 *   溢出时抛出：java.lang.OutOfMemoryError: Metaspace
 *
 * 生产环境常见于：
 * - 动态代理过多（CGLIB、JDK Proxy）
 * - Groovy 脚本热加载、大量 JSP 编译
 * - OSGi 等动态模块系统中 ClassLoader 泄漏
 *
 * 排查思路：
 * 1. jstat -gc <pid> 查看 MU（Metaspace Used）和 MC（Metaspace Capacity）列
 * 2. jcmd <pid> VM.classloader_stats 查看 ClassLoader 统计
 * 3. 如果 Metaspace 持续增长但类数量稳定，可能是 ClassLoader 泄漏
 * 4. 检查代码中是否频繁使用反射、CGLIB、动态脚本引擎
 */
@Service
public class MetaspaceOomService {

    private static final Logger log = LoggerFactory.getLogger(MetaspaceOomService.class);

    public void trigger() {
        log.warn("=== 场景3: Metaspace OOM 触发 ===");
        log.warn("使用 CGLIB 动态生成大量类, 预期 Metaspace 被打满...");

        List<Class<?>> classes = new ArrayList<>();
        int count = 0;
        try {
            while (true) {
                Enhancer enhancer = new Enhancer();
                enhancer.setSuperclass(Object.class);
                enhancer.setUseCache(false); // 禁用缓存, 每次都生成新类
                enhancer.setCallback((MethodInterceptor) (obj, method, args, proxy) -> {
                    return proxy.invokeSuper(obj, args);
                });
                Class<?> clazz = enhancer.create().getClass();
                classes.add(clazz);
                count++;
                if (count % 1000 == 0) {
                    log.info("已生成 {} 个类", count);
                }
            }
        } catch (OutOfMemoryError e) {
            log.error(">>> OOM 发生! 错误类型: {}", e.toString());
            log.error(">>> 已生成 {} 个类, 当前类实例数: {}",
                    count, classes.size());
            throw e;
        }
    }
}
