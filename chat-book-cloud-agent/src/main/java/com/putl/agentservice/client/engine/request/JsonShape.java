package com.putl.agentservice.client.engine.request;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** 各适配器共用的 JSON Schema 子集。工具实参在进入业务绑定前还要按相同的声明检查。 */
public final class JsonShape {
    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;
    private JsonShape() {}

    public static ObjectNode string() { return type("string"); }
    public static ObjectNode integer() { return type("integer"); }
    public static ObjectNode bool() { return type("boolean"); }
    public static ObjectNode array(JsonNode items) { return type("array").set("items", items); }

    public static ObjectNode choice(String... values) {
        var node = string();
        var options = node.putArray("enum");
        for (String value : values) options.add(value);
        return node;
    }

    public static ObjectNode nullable(JsonNode shape) {
        var node = JSON.objectNode();
        node.putArray("anyOf").add(shape).add(type("null"));
        return node;
    }

    public static ObjectNode object(Field... fields) {
        var result = type("object").put("additionalProperties", false);
        var properties = result.putObject("properties");
        var required = result.putArray("required");
        for (var field : fields) {
            properties.set(field.name(), field.shape());
            if (field.required()) required.add(field.name());
        }
        return result;
    }

    public record Field(String name, JsonNode shape, boolean required) {}
    public static Field field(String name, JsonNode shape) { return new Field(name, shape, true); }
    public static Field optional(String name, JsonNode shape) { return new Field(name, shape, false); }
    private static ObjectNode type(String type) { return JSON.objectNode().put("type", type); }

    public static boolean accepts(JsonNode shape, JsonNode value) {
        if (value == null) return false;
        if (shape.has("anyOf")) {
            for (var option : shape.path("anyOf")) if (accepts(option, value)) return true;
            return false;
        }
        if (shape.has("enum")) {
            for (var option : shape.path("enum")) if (option.equals(value)) return true;
            return false;
        }
        return switch (shape.path("type").asText()) {
            case "string" -> value.isTextual();
            case "integer" -> value.isIntegralNumber() && value.canConvertToInt();
            case "boolean" -> value.isBoolean();
            case "null" -> value.isNull();
            case "array" -> {
                if (!value.isArray()) yield false;
                for (var member : value) if (!accepts(shape.path("items"), member)) yield false;
                yield true;
            }
            case "object" -> {
                if (!value.isObject()) yield false;
                for (var key : shape.path("required")) if (!value.has(key.asText())) yield false;
                for (var it = value.fields(); it.hasNext();) {
                    var field = it.next();
                    if (!accepts(shape.path("properties").path(field.getKey()), field.getValue())) yield false;
                }
                yield true;
            }
            default -> false;
        };
    }
}
