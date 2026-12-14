package com.glihub.common.utils.json;

import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.TreeMap;
import tools.jackson.core.StreamWriteFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

/**
 * P2-02 Unified Jackson 3 JSON serializer/deserializer & canonical cross-language contract core.
 * - Uses Asia/Shanghai timezone and `yyyy-MM-dd HH:mm:ss` format for java.util.Date.
 * - Plain BigDecimal serialization (no scientific notation) and >53-bit Long safe serialization.
 * - Polymorphic default typing is strictly disabled (prevents gadget RCE instantiation).
 */
public final class JsonUtils
{
    public static final String CONTRACT_VERSION = "3.0";
    public static final String DATE_FORMAT_PATTERN = "yyyy-MM-dd HH:mm:ss";
    public static final TimeZone CHINA_TIMEZONE = TimeZone.getTimeZone("Asia/Shanghai");

    private static final JsonMapper MAPPER = buildMapper(true);
    private static final JsonMapper RAW_MAPPER = buildMapper(false);

    private JsonUtils()
    {
    }

    private static JsonMapper buildMapper(boolean jsSafeLong)
    {
        JsonMapper.Builder builder = JsonMapper.builder()
                .defaultTimeZone(CHINA_TIMEZONE)
                .defaultDateFormat(new SimpleDateFormat(DATE_FORMAT_PATTERN))
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                .configure(SerializationFeature.FAIL_ON_EMPTY_BEANS, false)
                .configure(StreamWriteFeature.WRITE_BIGDECIMAL_AS_PLAIN, true);
        if (jsSafeLong)
        {
            SimpleModule contractModule = new SimpleModule("GliHubContractModule");
            SafeJsLongSerializer safeLong = new SafeJsLongSerializer();
            contractModule.addSerializer(Long.class, safeLong);
            contractModule.addSerializer(Long.TYPE, safeLong);
            builder.addModule(contractModule);
        }
        return builder.build();
    }

    public static JsonMapper mapper()
    {
        return MAPPER;
    }

    public static String toJsonString(Object value)
    {
        if (value == null)
        {
            return null;
        }
        if (value instanceof String s)
        {
            return s;
        }
        return MAPPER.writeValueAsString(value);
    }

    public static byte[] toJsonBytes(Object value)
    {
        if (value == null)
        {
            return new byte[0];
        }
        return MAPPER.writeValueAsBytes(value);
    }

    public static JsonMap parseObject(String json)
    {
        if (json == null || json.isBlank())
        {
            return null;
        }
        return MAPPER.readValue(json, JsonMap.class);
    }

    public static JsonMap parseObjectOrEmpty(String json)
    {
        JsonMap parsed = parseObject(json);
        return parsed != null ? parsed : new JsonMap();
    }

    public static JsonMap parseObject(byte[] bytes)
    {
        if (bytes == null || bytes.length == 0)
        {
            return null;
        }
        return MAPPER.readValue(bytes, JsonMap.class);
    }

    public static <T> T parseObject(String json, Class<T> clazz)
    {
        if (json == null || json.isBlank())
        {
            return null;
        }
        return MAPPER.readValue(json, clazz);
    }

    public static <T> T parseObject(byte[] bytes, Class<T> clazz)
    {
        if (bytes == null || bytes.length == 0)
        {
            return null;
        }
        return MAPPER.readValue(bytes, clazz);
    }

    public static Object parse(String json)
    {
        if (json == null || json.isBlank())
        {
            return null;
        }
        String trimmed = json.trim();
        if (trimmed.startsWith("["))
        {
            return MAPPER.readValue(trimmed, JsonList.class);
        }
        if (trimmed.startsWith("{"))
        {
            return MAPPER.readValue(trimmed, JsonMap.class);
        }
        return MAPPER.readValue(trimmed, Object.class);
    }

    public static JsonList parseArray(String json)
    {
        if (json == null || json.isBlank())
        {
            return null;
        }
        return MAPPER.readValue(json, JsonList.class);
    }

    public static JsonList parseArrayOrEmpty(String json)
    {
        JsonList arr = parseArray(json);
        return arr != null ? arr : new JsonList();
    }

    public static <T> List<T> parseList(String json, Class<T> elementType)
    {
        if (json == null || json.isBlank())
        {
            return null;
        }
        JsonList raw = MAPPER.readValue(json, JsonList.class);
        return convertList(raw, elementType);
    }

    public static <T> T convertValue(Object fromValue, Class<T> toType)
    {
        if (fromValue == null)
        {
            return null;
        }
        if (toType.isInstance(fromValue))
        {
            return toType.cast(fromValue);
        }
        return MAPPER.convertValue(fromValue, toType);
    }

    public static <T> List<T> convertList(Object fromValue, Class<T> elementType)
    {
        if (fromValue == null)
        {
            return null;
        }
        if (!(fromValue instanceof Collection<?> coll))
        {
            throw new IllegalArgumentException("Expected JSON array collection, got: " + fromValue.getClass().getName());
        }
        List<T> out = new ArrayList<>(coll.size());
        for (Object item : coll)
        {
            out.add(convertValue(item, elementType));
        }
        return out;
    }

    /**
     * Canonical compact UTF-8 JSON with recursively sorted keys matching Python:
     * `json.dumps(obj, sort_keys=True, separators=(",", ":"), ensure_ascii=False)`
     */
    public static String toCanonicalJson(Object value, boolean includeNulls)
    {
        if (value == null)
        {
            return "null";
        }
        JsonNode node = RAW_MAPPER.valueToTree(value);
        Object canonicalTree = toCanonicalJavaTree(node, includeNulls);
        return RAW_MAPPER.writeValueAsString(canonicalTree);
    }

    public static byte[] toCanonicalJsonBytes(Object value, boolean includeNulls)
    {
        return toCanonicalJson(value, includeNulls).getBytes(StandardCharsets.UTF_8);
    }

    public static String normalizeCanonicalJson(String rawJson)
    {
        if (rawJson == null || rawJson.isBlank())
        {
            return "";
        }
        JsonNode node = RAW_MAPPER.readTree(rawJson);
        Object canonicalTree = toCanonicalJavaTree(node, true);
        return RAW_MAPPER.writeValueAsString(canonicalTree);
    }

    private static Object toCanonicalJavaTree(JsonNode node, boolean includeNulls)
    {
        if (node == null || node.isNull())
        {
            return null;
        }
        if (node.isObject())
        {
            TreeMap<String, Object> sorted = new TreeMap<>();
            for (Map.Entry<String, JsonNode> entry : node.properties())
            {
                if (entry.getValue().isNull() && !includeNulls)
                {
                    continue;
                }
                sorted.put(entry.getKey(), toCanonicalJavaTree(entry.getValue(), includeNulls));
            }
            return sorted;
        }
        if (node.isArray())
        {
            List<Object> list = new ArrayList<>(node.size());
            for (JsonNode child : node)
            {
                list.add(toCanonicalJavaTree(child, includeNulls));
            }
            return list;
        }
        if (node.isBoolean())
        {
            return node.booleanValue();
        }
        if (node.isIntegralNumber())
        {
            return node.bigIntegerValue();
        }
        if (node.isFloatingPointNumber() || node.isBigDecimal())
        {
            return node.decimalValue();
        }
        return node.asString();
    }
}
