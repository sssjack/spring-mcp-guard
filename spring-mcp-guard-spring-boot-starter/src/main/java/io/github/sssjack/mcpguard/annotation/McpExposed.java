package io.github.sssjack.mcpguard.annotation;

import java.lang.annotation.*;

/**
 * Explicitly expose one existing controller/service method as an MCP tool.
 * Methods without this annotation are never exposed (deny by default).
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface McpExposed {
    /** Tool name; defaults to the method name. */
    String name() default "";
    /** Human/agent readable description shown in tools/list. */
    String description() default "";
    /** Read-only tools may run immediately; write tools require human confirmation. */
    boolean readOnly() default false;
    /** Permission required from the caller, e.g. "order:read". Empty = denied by the default checker (fail-closed); always declare one. */
    String permission() default "";
}
