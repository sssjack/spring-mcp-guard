package io.github.sssjack.mcpguard.core;

import org.springframework.context.ApplicationContext;

import java.lang.reflect.Method;

/**
 * One exposed tool. When discovered from the Spring context the definition
 * keeps the bean name + context and resolves the bean at call time (so
 * prototype/request-scoped beans and later proxying behave correctly);
 * manually registered tools keep the instance they were registered with.
 */
public final class McpToolDefinition {
    private final String name;
    private final String description;
    private final boolean readOnly;
    private final String permission;
    private final Object bean;
    private final String beanName;
    private final ApplicationContext context;
    private final Method method;
    private final boolean destructive;
    private final boolean idempotent;

    public McpToolDefinition(String name, String description, boolean readOnly, String permission, Object bean, Method method) {
        this(name, description, readOnly, permission, bean, null, null, method, !readOnly, false);
    }
    public McpToolDefinition(String name, String description, boolean readOnly, String permission,
                             Object bean, String beanName, ApplicationContext context, Method method,
                             boolean destructive, boolean idempotent) {
        this.name = name; this.description = description; this.readOnly = readOnly;
        this.permission = permission; this.bean = bean; this.beanName = beanName;
        this.context = context; this.method = method;
        this.destructive = destructive; this.idempotent = idempotent;
    }
    public String getName() { return name; }
    public String getDescription() { return description; }
    public boolean isReadOnly() { return readOnly; }
    public String getPermission() { return permission; }
    public String getBeanName() { return beanName; }
    public Method getMethod() { return method; }
    public boolean isDestructive() { return destructive; }
    public boolean isIdempotent() { return idempotent; }
    /** Resolve the target bean: fresh {@code getBean} for context-registered tools, else the stored instance. */
    public Object getBean() {
        if (context != null && beanName != null) return context.getBean(beanName);
        return bean;
    }
}
