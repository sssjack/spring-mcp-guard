package io.github.sssjack.mcpguard.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.Map;

/**
 * Invokes an exposed method, converting JSON arguments by parameter name.
 * Compile with -parameters (the parent POM does) so names are available.
 * A single Map/JsonNode parameter receives the whole arguments object.
 */
public class McpToolInvoker {
    private final ObjectMapper mapper;
    public McpToolInvoker(ObjectMapper mapper) { this.mapper = mapper; }

    public Object invoke(McpToolDefinition tool, JsonNode arguments) throws Exception {
        Method method = tool.getMethod();
        Parameter[] params = method.getParameters();
        if (params.length > 0 && (arguments == null || !arguments.isObject())) {
            throw new IllegalArgumentException("arguments must be a JSON object");
        }
        if (arguments != null && arguments.isObject()) {
            java.util.Set<String> known = new java.util.HashSet<String>();
            for (Parameter param : params) known.add(param.getName());
            java.util.Iterator<String> fields = arguments.fieldNames();
            while (fields.hasNext()) {
                String f = fields.next();
                if (!known.contains(f) && !(params.length == 1 && Map.class.isAssignableFrom(params[0].getType()))) {
                    throw new IllegalArgumentException("Unknown argument: " + f);
                }
            }
        }
        Object[] args = new Object[params.length];
        for (int i = 0; i < params.length; i++) {
            Class<?> type = params[i].getType();
            if (JsonNode.class.isAssignableFrom(type)) {
                args[i] = arguments;
            } else if (Map.class.isAssignableFrom(type) && params.length == 1) {
                args[i] = arguments == null ? null : mapper.convertValue(arguments, Map.class);
            } else {
                JsonNode node = arguments == null ? null : arguments.get(params[i].getName());
                if (node == null || node.isNull()) {
                    if (type.isPrimitive()) throw new IllegalArgumentException("Missing argument: " + params[i].getName());
                    args[i] = null;
                } else {
                    args[i] = mapper.convertValue(node, type);
                }
            }
        }
        try {
            return method.invoke(tool.getBean(), args);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception) throw (Exception) cause;
            throw e;
        }
    }
}
