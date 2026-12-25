package io.github.sssjack.mcpguard.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.sssjack.mcpguard.annotation.McpParam;

import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Parameter;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Recursive JSON Schema generation for tool inputs: DTO fields and getter
 * properties, collection {@code items}, map {@code additionalProperties},
 * enum values, date/time formats, {@link Optional} as non-required.
 * Cyclic DTO graphs are cut off by a depth cap plus a per-path type set.
 */
public class McpSchemaGenerator {
    static final int MAX_DEPTH = 8;
    private final ObjectMapper mapper;

    public McpSchemaGenerator(ObjectMapper mapper) {
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    public ObjectNode inputSchema(McpToolDefinition tool) {
        Parameter[] params = tool.getMethod().getParameters();
        boolean singleMapOrNode = params.length == 1
                && (Map.class.isAssignableFrom(params[0].getType())
                    || JsonNode.class.isAssignableFrom(params[0].getType()));
        ObjectNode schema = mapper.createObjectNode();
        schema.put("type", "object");
        if (singleMapOrNode) {
            // Whole arguments object goes to the parameter; keys are the caller's.
            schema.put("additionalProperties", true);
            return schema;
        }
        ObjectNode props = schema.putObject("properties");
        ArrayNode required = schema.putArray("required");
        for (Parameter param : params) {
            boolean optional = param.getType() == Optional.class;
            Type type = optional ? McpToolInvoker.optionalInnerType(param) : param.getParameterizedType();
            ObjectNode prop = schemaFor(type, 0, new HashSet<Class<?>>());
            McpParam ann = param.getAnnotation(McpParam.class);
            if (ann != null && !ann.description().isEmpty()) prop.put("description", ann.description());
            props.set(param.getName(), prop);
            if (!optional && (ann == null || ann.required())) required.add(param.getName());
        }
        schema.put("additionalProperties", false);
        return schema;
    }

    ObjectNode schemaFor(Type type, int depth, Set<Class<?>> path) {
        ObjectNode node = mapper.createObjectNode();
        if (depth > MAX_DEPTH) {
            node.put("type", "object");
            node.put("description", "nested value (schema depth limit reached)");
            return node;
        }
        if (type instanceof WildcardType) {
            Type[] upper = ((WildcardType) type).getUpperBounds();
            return schemaFor(upper.length == 0 ? Object.class : upper[0], depth, path);
        }
        if (type instanceof TypeVariable) {
            Type[] bounds = ((TypeVariable<?>) type).getBounds();
            return schemaFor(bounds.length == 0 ? Object.class : bounds[0], depth, path);
        }
        if (type instanceof GenericArrayType) {
            node.put("type", "array");
            node.set("items", schemaFor(((GenericArrayType) type).getGenericComponentType(), depth + 1, path));
            return node;
        }
        Class<?> raw = McpToolInvoker.rawClass(type);
        Type[] actual = type instanceof ParameterizedType
                ? ((ParameterizedType) type).getActualTypeArguments() : new Type[0];

        if (raw == Object.class || JsonNode.class.isAssignableFrom(raw)) return node; // any value
        if (raw == Optional.class) {
            return schemaFor(actual.length == 1 ? actual[0] : Object.class, depth, path);
        }
        if (raw == String.class || CharSequence.class.isAssignableFrom(raw)
                || raw == char.class || raw == Character.class) {
            node.put("type", "string");
            return node;
        }
        if (raw == UUID.class) {
            node.put("type", "string"); node.put("format", "uuid");
            return node;
        }
        if (raw.isEnum()) {
            node.put("type", "string");
            ArrayNode values = node.putArray("enum");
            Object[] constants = raw.getEnumConstants();
            if (constants != null) for (Object c : constants) values.add(((Enum<?>) c).name());
            return node;
        }
        if (raw == boolean.class || raw == Boolean.class) {
            node.put("type", "boolean");
            return node;
        }
        if (McpToolInvoker.isIntegral(raw)) {
            node.put("type", "integer");
            if (raw == int.class || raw == Integer.class) node.put("format", "int32");
            else if (raw == long.class || raw == Long.class) node.put("format", "int64");
            return node;
        }
        if (McpToolInvoker.isFloating(raw)) {
            node.put("type", "number");
            if (raw == float.class || raw == Float.class) node.put("format", "float");
            else if (raw == double.class || raw == Double.class) node.put("format", "double");
            return node;
        }
        if (raw == LocalDate.class || raw == java.sql.Date.class) {
            node.put("type", "string"); node.put("format", "date");
            return node;
        }
        if (raw == LocalTime.class || raw == java.sql.Time.class) {
            node.put("type", "string"); node.put("format", "time");
            return node;
        }
        if (McpToolInvoker.isDateTime(raw)) {
            node.put("type", "string"); node.put("format", "date-time");
            return node;
        }
        if (raw.isArray()) {
            node.put("type", "array");
            node.set("items", schemaFor(raw.getComponentType(), depth + 1, path));
            return node;
        }
        if (Collection.class.isAssignableFrom(raw)) {
            node.put("type", "array");
            node.set("items", schemaFor(actual.length == 1 ? actual[0] : Object.class, depth + 1, path));
            return node;
        }
        if (Map.class.isAssignableFrom(raw)) {
            node.put("type", "object");
            if (actual.length == 2) node.set("additionalProperties", schemaFor(actual[1], depth + 1, path));
            else node.put("additionalProperties", true);
            return node;
        }
        // DTO / POJO
        node.put("type", "object");
        if (path.contains(raw)) {
            node.put("description", "recursive " + raw.getSimpleName() + " (schema cycle cut off)");
            return node;
        }
        Set<Class<?>> childPath = new HashSet<Class<?>>(path);
        childPath.add(raw);
        Map<String, Type> properties = dtoProperties(raw);
        if (!properties.isEmpty()) {
            ObjectNode props = node.putObject("properties");
            ArrayNode required = node.putArray("required");
            for (Map.Entry<String, Type> e : properties.entrySet()) {
                props.set(e.getKey(), schemaFor(e.getValue(), depth + 1, childPath));
                Class<?> propRaw = McpToolInvoker.rawClass(e.getValue());
                if (propRaw.isPrimitive()) required.add(e.getKey());
            }
            if (required.size() == 0) node.remove("required");
            node.put("additionalProperties", false);
        }
        return node;
    }

    /** Fields (incl. inherited) merged with public getter properties; field type wins on a clash. */
    private Map<String, Type> dtoProperties(Class<?> raw) {
        Map<String, Type> properties = new LinkedHashMap<String, Type>();
        for (Class<?> c = raw; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field field : c.getDeclaredFields()) {
                int mod = field.getModifiers();
                if (Modifier.isStatic(mod) || Modifier.isTransient(mod) || field.isSynthetic()) continue;
                if (!properties.containsKey(field.getName())) {
                    properties.put(field.getName(), field.getGenericType());
                }
            }
        }
        for (Method method : raw.getMethods()) {
            if (method.getParameterCount() != 0 || method.getReturnType() == void.class
                    || Modifier.isStatic(method.getModifiers()) || method.getDeclaringClass() == Object.class) {
                continue;
            }
            String name = method.getName();
            String property = null;
            if (name.startsWith("get") && name.length() > 3) property = decapitalize(name.substring(3));
            else if (name.startsWith("is") && name.length() > 2
                    && (method.getReturnType() == boolean.class || method.getReturnType() == Boolean.class)) {
                property = decapitalize(name.substring(2));
            }
            if (property != null && !properties.containsKey(property)) {
                properties.put(property, method.getGenericReturnType());
            }
        }
        return properties;
    }
    private static String decapitalize(String s) {
        if (s.length() > 1 && Character.isUpperCase(s.charAt(0)) && Character.isUpperCase(s.charAt(1))) return s;
        return Character.toLowerCase(s.charAt(0)) + s.substring(1);
    }
}
