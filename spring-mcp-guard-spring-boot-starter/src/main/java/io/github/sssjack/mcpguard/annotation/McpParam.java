package io.github.sssjack.mcpguard.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Optional per-parameter metadata for an {@link McpExposed} method.
 *
 * <p>By default every parameter is required: a missing argument or an explicit
 * JSON {@code null} is a validation error. The exceptions are
 * {@link java.util.Optional} parameters (always optional) and parameters
 * annotated with {@code @McpParam(required = false)}.</p>
 */
@Target(ElementType.PARAMETER)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface McpParam {
    /** Description shown for this parameter in the generated input schema. */
    String description() default "";
    /** Whether the caller must supply a non-null value. */
    boolean required() default true;
}
