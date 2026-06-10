package com.oom.demo.service;

import net.sf.cglib.proxy.Enhancer;
import net.sf.cglib.proxy.MethodInterceptor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 场景3: Metaspace OOM.
 *
 * 使用 CGLIB 动态生成大量的类，填满 Metaspace。
 * 生产环境常见于：动态代理过多、Groovy 脚本热加载、大量 JSP 编译等场景。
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
