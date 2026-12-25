package io.swagger.v3.oas.annotations;
import java.lang.annotation.*;
/** Test fixture standing in for the real Swagger annotation (same FQCN the scanner probes for). */
@Target(ElementType.METHOD) @Retention(RetentionPolicy.RUNTIME)
public @interface Operation { String summary() default ""; }
