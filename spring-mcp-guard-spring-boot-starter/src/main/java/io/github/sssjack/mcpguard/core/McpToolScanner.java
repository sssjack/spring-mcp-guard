package io.github.sssjack.mcpguard.core;

import io.github.sssjack.mcpguard.annotation.McpExposed;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.BeansException;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Controller;
import org.springframework.util.ClassUtils;
import org.springframework.util.ReflectionUtils;
import org.springframework.web.bind.annotation.RestController;

import java.lang.reflect.Method;
import java.util.*;

/**
 * Collects ONLY methods annotated with @McpExposed on controller beans.
 * Everything else stays invisible to MCP clients (deny by default).
 */
public class McpToolScanner implements ApplicationContextAware, SmartInitializingSingleton {
    private volatile Map<String, McpToolDefinition> tools = Collections.emptyMap();

    private ApplicationContext context;
    public McpToolScanner() { }
    @Override public void setApplicationContext(ApplicationContext context) throws BeansException { this.context = context; }
    /** Scan after all singletons exist, avoiding a bean-creation cycle with the MCP controller. */
    @Override public void afterSingletonsInstantiated() {
        if (context == null) return;
        Set<Object> beans = new LinkedHashSet<Object>();
        beans.addAll(context.getBeansWithAnnotation(RestController.class).values());
        beans.addAll(context.getBeansWithAnnotation(Controller.class).values());
        scan(beans);
    }

    /** For tests / manual registration. */
    public McpToolScanner(Collection<?> beans) { scan(beans); }

    private void scan(Collection<?> beans) {
        final Map<String, McpToolDefinition> found = new LinkedHashMap<String, McpToolDefinition>();
        for (final Object bean : beans) {
            Class<?> targetClass = AopUtils.getTargetClass(bean);
            ReflectionUtils.doWithMethods(targetClass, new ReflectionUtils.MethodCallback() {
                @Override public void doWith(Method method) {
                    if (!java.lang.reflect.Modifier.isPublic(method.getModifiers())) return;
                    McpExposed ann = AnnotatedElementUtils.findMergedAnnotation(method, McpExposed.class);
                    if (ann == null) return;
                    for (java.lang.reflect.Parameter param : method.getParameters()) {
                        if (param.getName().matches("arg\\d+")) {
                            throw new IllegalStateException("Parameter names unavailable for " + method
                                    + "; compile with -parameters");
                        }
                    }
                    String name = ann.name().isEmpty() ? method.getName() : ann.name();
                    if (found.containsKey(name)) {
                        throw new IllegalStateException("Duplicate MCP tool name: " + name);
                    }
                    method.setAccessible(true);
                    found.put(name, new McpToolDefinition(name, ann.description(), ann.readOnly(), ann.permission(), bean, method));
                }
            });
        }
        tools = Collections.unmodifiableMap(found);
    }

    public Collection<McpToolDefinition> getTools() { return tools.values(); }
    public McpToolDefinition getTool(String name) { return tools.get(name); }
}
