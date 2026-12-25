package io.github.sssjack.mcpguard.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Explicitly expose one existing controller/service method as an MCP tool.
 * Methods without this annotation are never exposed (deny by default).
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface McpExposed {
    /** Tool name; defaults to the method name. Allowed characters: letters, digits, {@code _ . -}. */
    String name() default "";
    /**
     * Description shown in tools/list. When empty, the scanner falls back to a Swagger
     * {@code @Operation(summary)} / {@code @ApiOperation(value)} annotation if present
     * (detected by annotation class name, no Swagger dependency), and finally to a
     * description generated from the method name.
     */
    String description() default "";
    /** Read-only tools may run immediately; write tools require human confirmation. */
    boolean readOnly() default false;
    /** Permission required from the caller, e.g. "order:read". Empty = denied by the default checker (fail-closed); always declare one. */
    String permission() default "";
    /** MCP {@code destructiveHint}. Only meaningful for write tools; read-only tools always report {@code false}. */
    boolean destructive() default true;
    /** MCP {@code idempotentHint}: repeating the call with the same arguments has no additional effect. */
    boolean idempotent() default false;
}
