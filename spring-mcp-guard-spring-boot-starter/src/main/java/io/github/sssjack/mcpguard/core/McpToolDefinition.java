package io.github.sssjack.mcpguard.core;

import java.lang.reflect.Method;

public final class McpToolDefinition {
    private final String name;
    private final String description;
    private final boolean readOnly;
    private final String permission;
    private final Object bean;
    private final Method method;

    public McpToolDefinition(String name, String description, boolean readOnly, String permission, Object bean, Method method) {
        this.name = name; this.description = description; this.readOnly = readOnly;
        this.permission = permission; this.bean = bean; this.method = method;
    }
    public String getName() { return name; }
    public String getDescription() { return description; }
    public boolean isReadOnly() { return readOnly; }
    public String getPermission() { return permission; }
    public Object getBean() { return bean; }
    public Method getMethod() { return method; }
}
