package io.github.sssjack.mcpguard.core;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.exc.UnrecognizedPropertyException;
import com.fasterxml.jackson.databind.type.LogicalType;
import io.github.sssjack.mcpguard.annotation.McpParam;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Collection;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Validates/converts JSON arguments by parameter name and invokes an exposed method.
 * Compile with -parameters (the parent POM does) so names are available.
 * A single Map/JsonNode parameter receives the whole arguments object.
 *
 * <p>Validation is strict and fail-closed: every parameter is required unless it
 * is {@link Optional} or annotated {@code @McpParam(required = false)}; unknown
 * argument names are rejected (except for a single Map/JsonNode parameter);
 * scalar JSON types must match the Java type (the string {@code "42"} is not a
 * {@code long}, {@code 1.5} is not a {@code long}); conversion uses a hardened
 * copy of the application mapper (unknown DTO properties fail, default typing
 * off, null-for-primitive fails, float-to-int truncation off). Error messages
 * name the parameter and the expected type but never echo the supplied value.</p>
 */
public class McpToolInvoker {
    private final ObjectMapper mapper;

    public McpToolInvoker(ObjectMapper mapper) {
        this.mapper = hardenedCopy(mapper == null ? new ObjectMapper() : mapper);
    }

    static ObjectMapper hardenedCopy(ObjectMapper source) {
        ObjectMapper copy = source.copy();
        copy.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true);
        copy.configure(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES, true);
        copy.configure(DeserializationFeature.ACCEPT_FLOAT_AS_INT, false);
        copy.deactivateDefaultTyping();
        registerWellKnownModule(copy, "com.fasterxml.jackson.datatype.jsr310.JavaTimeModule");
        registerWellKnownModule(copy, "com.fasterxml.jackson.datatype.jdk8.Jdk8Module");
        // No silent string<->number/boolean coercion, at any nesting level.
        copy.coercionConfigFor(LogicalType.Integer).setCoercion(CoercionInputShape.String, CoercionAction.Fail);
        copy.coercionConfigFor(LogicalType.Float).setCoercion(CoercionInputShape.String, CoercionAction.Fail);
        copy.coercionConfigFor(LogicalType.Boolean)
                .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail);
        copy.coercionConfigFor(LogicalType.Textual)
                .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail);
        return copy;
    }

    /**
     * If the jsr310/jdk8 datatype modules are on the classpath but the supplied
     * mapper never registered them (plain ObjectMapper outside Spring Boot),
     * register them so java.time / Optional DTO fields convert. No compile-time
     * dependency; a no-op when absent or already registered.
     */
    private static void registerWellKnownModule(ObjectMapper copy, String className) {
        try {
            if (copy.getRegisteredModuleIds().contains(className)) return;
            Class<?> moduleClass = Class.forName(className);
            Object module = moduleClass.getDeclaredConstructor().newInstance();
            copy.registerModule((com.fasterxml.jackson.databind.Module) module);
        } catch (Throwable ignored) {
            // module absent or not instantiable: date/Optional conversion stays as-is
        }
    }

    /** Convert-only validation. Throws IllegalArgumentException with a caller-safe message. */
    public Object[] validate(McpToolDefinition tool, JsonNode arguments) {
        Parameter[] params = tool.getMethod().getParameters();
        boolean singleMapOrNode = params.length == 1
                && (Map.class.isAssignableFrom(params[0].getType())
                    || JsonNode.class.isAssignableFrom(params[0].getType()));
        if (arguments != null && !arguments.isNull() && !arguments.isObject()) {
            throw new IllegalArgumentException("arguments must be a JSON object");
        }
        JsonNode args = (arguments == null || arguments.isNull()) ? null : arguments;
        if (args != null && !singleMapOrNode) {
            Set<String> known = new HashSet<String>();
            for (Parameter param : params) known.add(param.getName());
            Iterator<String> fields = args.fieldNames();
            while (fields.hasNext()) {
                String f = fields.next();
                if (!known.contains(f)) throw new IllegalArgumentException("Unknown argument: " + f);
            }
        }
        Object[] converted = new Object[params.length];
        for (int i = 0; i < params.length; i++) {
            converted[i] = convertParameter(params[i], args, singleMapOrNode);
        }
        return converted;
    }

    private Object convertParameter(Parameter param, JsonNode args, boolean singleMapOrNode) {
        Class<?> type = param.getType();
        boolean optional = type == Optional.class;
        McpParam ann = param.getAnnotation(McpParam.class);
        boolean required = !optional && (ann == null || ann.required());
        JsonNode node;
        if (singleMapOrNode) {
            node = args;
        } else {
            node = args == null ? null : args.get(param.getName());
        }
        if (node == null || node.isNull()) {
            if (optional) return Optional.empty();
            if (required) {
                throw new IllegalArgumentException("Missing required argument '" + param.getName()
                        + "' (expected " + typeName(param.getParameterizedType()) + ")");
            }
            return type.isPrimitive() ? primitiveDefault(type) : null;
        }
        if (JsonNode.class.isAssignableFrom(type) && singleMapOrNode) return node.deepCopy();
        Type targetType = param.getParameterizedType();
        Class<?> rawTarget = type;
        if (optional) {
            targetType = optionalInnerType(param);
            rawTarget = rawClass(targetType);
            if (JsonNode.class.isAssignableFrom(rawTarget)) return Optional.of(node.deepCopy());
        }
        checkScalarKind(param.getName(), node, rawTarget, targetType);
        try {
            Object value = mapper.convertValue(node, mapper.getTypeFactory().constructType(targetType));
            return optional ? Optional.ofNullable(value) : value;
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(invalidMessage(param, e));
        }
    }

    private String invalidMessage(Parameter param, IllegalArgumentException e) {
        Throwable cause = e;
        while (cause != null) {
            if (cause instanceof UnrecognizedPropertyException) {
                return "Invalid argument '" + param.getName() + "': unknown property '"
                        + ((UnrecognizedPropertyException) cause).getPropertyName() + "'";
            }
            cause = cause.getCause();
        }
        return "Invalid argument '" + param.getName() + "' (expected "
                + typeName(param.getParameterizedType()) + ")";
    }

    /** Reject JSON scalars whose kind does not match the Java type before Jackson sees them. */
    private void checkScalarKind(String name, JsonNode node, Class<?> raw, Type targetType) {
        if (raw == Object.class || JsonNode.class.isAssignableFrom(raw)) return;
        boolean ok;
        if (raw == String.class || CharSequence.class.isAssignableFrom(raw)
                || raw == char.class || raw == Character.class || raw.isEnum()
                || java.util.UUID.class == raw || isDateTime(raw)) {
            ok = node.isTextual();
        } else if (raw == boolean.class || raw == Boolean.class) {
            ok = node.isBoolean();
        } else if (isIntegral(raw)) {
            ok = node.isIntegralNumber()
                    && (raw != int.class && raw != Integer.class || node.canConvertToInt())
                    && (raw != long.class && raw != Long.class || node.canConvertToLong());
        } else if (isFloating(raw)) {
            ok = node.isNumber();
        } else if (Collection.class.isAssignableFrom(raw) || raw.isArray()) {
            ok = node.isArray();
        } else if (Map.class.isAssignableFrom(raw)) {
            ok = node.isObject();
        } else {
            ok = node.isObject(); // DTO / POJO
        }
        if (!ok) {
            throw new IllegalArgumentException("Invalid argument '" + name + "' (expected "
                    + typeName(targetType) + ")");
        }
    }

    static boolean isIntegral(Class<?> raw) {
        return raw == byte.class || raw == Byte.class || raw == short.class || raw == Short.class
                || raw == int.class || raw == Integer.class || raw == long.class || raw == Long.class
                || raw == BigInteger.class;
    }
    static boolean isFloating(Class<?> raw) {
        return raw == float.class || raw == Float.class || raw == double.class || raw == Double.class
                || raw == BigDecimal.class;
    }
    static boolean isDateTime(Class<?> raw) {
        return java.util.Date.class.isAssignableFrom(raw)
                || raw.getName().startsWith("java.time.");
    }
    private static Object primitiveDefault(Class<?> type) {
        if (type == boolean.class) return Boolean.FALSE;
        if (type == char.class) return Character.valueOf('\0');
        if (type == byte.class) return Byte.valueOf((byte) 0);
        if (type == short.class) return Short.valueOf((short) 0);
        if (type == int.class) return Integer.valueOf(0);
        if (type == long.class) return Long.valueOf(0L);
        if (type == float.class) return Float.valueOf(0f);
        return Double.valueOf(0d);
    }
    static Type optionalInnerType(Parameter param) {
        Type t = param.getParameterizedType();
        if (t instanceof ParameterizedType) {
            Type[] actual = ((ParameterizedType) t).getActualTypeArguments();
            if (actual.length == 1) return actual[0];
        }
        return Object.class;
    }
    static Class<?> rawClass(Type type) {
        if (type instanceof Class) return (Class<?>) type;
        if (type instanceof ParameterizedType) return rawClass(((ParameterizedType) type).getRawType());
        return Object.class;
    }
    static String typeName(Type type) {
        if (type instanceof Class) {
            Class<?> c = (Class<?>) type;
            return c.isArray() ? typeName(c.getComponentType()) + "[]" : c.getSimpleName();
        }
        if (type instanceof ParameterizedType) {
            ParameterizedType pt = (ParameterizedType) type;
            StringBuilder sb = new StringBuilder(typeName(pt.getRawType())).append('<');
            Type[] actual = pt.getActualTypeArguments();
            for (int i = 0; i < actual.length; i++) {
                if (i > 0) sb.append(", ");
                sb.append(typeName(actual[i]));
            }
            return sb.append('>').toString();
        }
        return String.valueOf(type);
    }

    public Object invoke(McpToolDefinition tool, JsonNode arguments) throws Exception {
        return invokeValidated(tool, validate(tool, arguments));
    }

    public Object invokeValidated(McpToolDefinition tool, Object[] args) throws Exception {
        Object bean = tool.getBean();
        Method method = resolveInvocable(tool.getMethod(), bean);
        try {
            return method.invoke(bean, args);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception) throw (Exception) cause;
            if (cause instanceof Error) throw (Error) cause;
            throw e;
        }
    }

    /**
     * The scanned method comes from the target class. On a JDK dynamic proxy that
     * method is not invocable (the proxy only implements interfaces), so resolve
     * the matching interface method; on a CGLIB proxy / plain bean the target
     * method (made accessible) works as-is.
     */
    static Method resolveInvocable(Method method, Object bean) {
        if (bean == null) return method;
        if (method.getDeclaringClass().isInstance(bean)) {
            try { method.setAccessible(true); } catch (RuntimeException ignored) { }
            return method;
        }
        Method onBean = findMethod(bean.getClass(), method);
        if (onBean != null) return onBean;
        for (Class<?> iface : allInterfaces(bean.getClass())) {
            Method m = findMethod(iface, method);
            if (m != null) return m;
        }
        return method; // will fail with a clear IllegalArgumentException at invoke time
    }
    private static Method findMethod(Class<?> type, Method method) {
        try {
            Method m = type.getMethod(method.getName(), method.getParameterTypes());
            try { m.setAccessible(true); } catch (RuntimeException ignored) { }
            return m;
        } catch (NoSuchMethodException e) {
            return null;
        }
    }
    private static Set<Class<?>> allInterfaces(Class<?> type) {
        Set<Class<?>> out = new HashSet<Class<?>>();
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            collectInterfaces(c, out);
        }
        return out;
    }
    private static void collectInterfaces(Class<?> type, Set<Class<?>> out) {
        for (Class<?> iface : type.getInterfaces()) {
            if (out.add(iface)) collectInterfaces(iface, out);
        }
    }
}
