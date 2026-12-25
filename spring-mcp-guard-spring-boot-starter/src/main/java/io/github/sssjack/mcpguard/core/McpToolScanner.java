package io.github.sssjack.mcpguard.core;

import io.github.sssjack.mcpguard.annotation.McpExposed;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Controller;
import org.springframework.stereotype.Service;
import org.springframework.util.ReflectionUtils;
import org.springframework.web.bind.annotation.RestController;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Collects ONLY methods annotated with @McpExposed on controller/service/component
 * beans. Everything else stays invisible to MCP clients (deny by default).
 *
 * <p>Scanning problems (duplicate or illegal tool name, unavailable parameter
 * names) skip the offending tool with an ERROR log instead of failing startup:
 * one bad annotation must not take the whole application down, and the tool
 * stays unexposed (fail-closed).</p>
 */
public class McpToolScanner implements ApplicationContextAware, SmartInitializingSingleton {
    private static final Log LOG = LogFactory.getLog(McpToolScanner.class);
    private static final Pattern TOOL_NAME = Pattern.compile("^[A-Za-z0-9_.-]{1,64}$");
    private volatile Map<String, McpToolDefinition> tools = Collections.emptyMap();
    private ApplicationContext context;

    public McpToolScanner() { }
    @Override public void setApplicationContext(ApplicationContext context) throws BeansException { this.context = context; }

    /** Scan after all singletons exist, avoiding a bean-creation cycle with the MCP controller. */
    @Override public void afterSingletonsInstantiated() {
        if (context == null) return;
        List<BeanRef> refs = new ArrayList<BeanRef>();
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
        Class<?>[] stereotypes = new Class<?>[]{RestController.class, Controller.class, Service.class, Component.class};
        for (Class<?> stereotype : stereotypes) {
            String[] names = context.getBeanNamesForAnnotation((Class<? extends Annotation>) stereotype);
            for (String name : names) {
                Object bean;
                try {
                    bean = context.getBean(name);
                } catch (BeansException e) {
                    LOG.error("spring-mcp-guard: cannot obtain bean '" + name + "' for tool scanning, skipping it", e);
                    continue;
                }
                if (bean != null && seen.add(bean)) refs.add(new BeanRef(bean, name));
            }
        }
        scan(refs);
    }

    /** For tests / manual registration. The given instances are kept and invoked directly. */
    public McpToolScanner(Collection<?> beans) {
        List<BeanRef> refs = new ArrayList<BeanRef>();
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
        if (beans != null) {
            for (Object bean : beans) {
                if (bean != null && seen.add(bean)) refs.add(new BeanRef(bean, null));
            }
        }
        scan(refs);
    }

    private void scan(List<BeanRef> refs) {
        final Map<String, McpToolDefinition> found = new LinkedHashMap<String, McpToolDefinition>();
        for (final BeanRef ref : refs) {
            Class<?> targetClass = AopUtils.getTargetClass(ref.bean);
            ReflectionUtils.doWithMethods(targetClass, new ReflectionUtils.MethodCallback() {
                @Override public void doWith(Method method) {
                    if (!Modifier.isPublic(method.getModifiers())) return;
                    McpExposed ann = AnnotatedElementUtils.findMergedAnnotation(method, McpExposed.class);
                    if (ann == null) return;
                    register(found, ref, method, ann);
                }
            });
        }
        tools = Collections.unmodifiableMap(found);
        if (found.isEmpty()) {
            LOG.warn("spring-mcp-guard: 0 MCP tools exposed. Check that (1) methods carry @McpExposed, "
                    + "(2) their beans are @RestController/@Controller/@Service/@Component, "
                    + "(3) the methods are public, and (4) spring.mcp.guard.enabled is not false.");
        } else {
            LOG.info("spring-mcp-guard: exposed " + found.size() + " MCP tool(s): " + found.keySet());
        }
    }

    private void register(Map<String, McpToolDefinition> found, BeanRef ref, Method method, McpExposed ann) {
        String name = ann.name().isEmpty() ? method.getName() : ann.name();
        if (!TOOL_NAME.matcher(name).matches()) {
            LOG.error("spring-mcp-guard: skipping tool with illegal name '" + name + "' on " + method
                    + " (allowed: letters, digits, _ . -, max 64 chars)");
            return;
        }
        if (found.containsKey(name)) {
            LOG.error("spring-mcp-guard: skipping duplicate MCP tool name '" + name + "' on " + method
                    + "; the first registration wins");
            return;
        }
        for (Parameter param : method.getParameters()) {
            if (param.getName().matches("arg\\d+")) {
                LOG.error("spring-mcp-guard: skipping tool '" + name + "' on " + method
                        + ": parameter names unavailable, compile with -parameters");
                return;
            }
        }
        if (ann.permission() == null || ann.permission().trim().isEmpty()) {
            LOG.warn("spring-mcp-guard: tool '" + name + "' on " + method + " declares no permission; "
                    + "the default checker will deny every caller (fail-closed). Declare permission=... to open it.");
        }
        try { method.setAccessible(true); } catch (RuntimeException ignored) { }
        String description = resolveDescription(method, ann);
        found.put(name, new McpToolDefinition(name, description, ann.readOnly(), ann.permission(),
                ref.bean, ref.beanName, ref.beanName == null ? null : context, method,
                ann.readOnly() ? false : ann.destructive(), ann.idempotent()));
    }

    private String resolveDescription(Method method, McpExposed ann) {
        if (ann.description() != null && !ann.description().trim().isEmpty()) return ann.description();
        String swagger = swaggerDescription(method);
        if (swagger != null && !swagger.trim().isEmpty()) return swagger;
        return generatedDescription(method, ann);
    }

    /**
     * Read Swagger/OpenAPI summary without a compile-time dependency: match the
     * annotation by class name and invoke its accessor reflectively.
     * {@code @Operation(summary)} (OpenAPI 3) and {@code @ApiOperation(value)} (Swagger 2).
     */
    private String swaggerDescription(Method method) {
        for (Annotation annotation : method.getAnnotations()) {
            String type = annotation.annotationType().getName();
            String accessor = null;
            if ("io.swagger.v3.oas.annotations.Operation".equals(type)) accessor = "summary";
            else if ("io.swagger.annotations.ApiOperation".equals(type)) accessor = "value";
            if (accessor == null) continue;
            try {
                Object value = annotation.annotationType().getMethod(accessor).invoke(annotation);
                if (value instanceof String && !((String) value).trim().isEmpty()) return (String) value;
            } catch (Exception e) {
                LOG.warn("spring-mcp-guard: cannot read " + type + "(" + accessor + ") on " + method, e);
            }
        }
        return null;
    }

    private String generatedDescription(Method method, McpExposed ann) {
        StringBuilder words = new StringBuilder();
        String name = method.getName();
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (i == 0) words.append(Character.toUpperCase(c));
            else if (Character.isUpperCase(c)) words.append(' ').append(Character.toLowerCase(c));
            else words.append(c);
        }
        return words.toString() + (ann.readOnly() ? " (read-only)" : " (write, requires human confirmation)");
    }

    public Collection<McpToolDefinition> getTools() { return tools.values(); }
    public McpToolDefinition getTool(String name) { return name == null ? null : tools.get(name); }

    private static final class BeanRef {
        final Object bean; final String beanName;
        BeanRef(Object bean, String beanName) { this.bean = bean; this.beanName = beanName; }
    }
}
