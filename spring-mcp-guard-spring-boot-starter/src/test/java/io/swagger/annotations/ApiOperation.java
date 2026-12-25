package io.swagger.annotations;
import java.lang.annotation.*;
/** Test fixture standing in for the real Swagger 2 annotation (same FQCN the scanner probes for). */
@Target(ElementType.METHOD) @Retention(RetentionPolicy.RUNTIME)
public @interface ApiOperation { String value() default ""; }
