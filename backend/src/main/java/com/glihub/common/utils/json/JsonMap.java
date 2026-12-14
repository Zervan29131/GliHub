package com.glihub.common.utils.json;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lightweight LinkedHashMap-backed JSON object adapter over Jackson 3, preserving insertion
 * order and typed getters without third-party JSONObject runtime dependencies.
 */
public class JsonMap extends LinkedHashMap<String, Object>
{
    private static final long serialVersionUID = 1L;

    public JsonMap()
    {
        super();
    }

    public JsonMap(Map<String, ?> map)
    {
        super();
        if (map != null)
        {
            putAll(map);
        }
    }

    public JsonMap fluentPut(String key, Object value)
    {
        put(key, value);
        return this;
    }

    public String getString(String key)
    {
        Object v = get(key);
        return v == null ? null : String.valueOf(v);
    }

    public Integer getInteger(String key)
    {
        Object v = get(key);
        if (v == null)
        {
            return null;
        }
        if (v instanceof Number n)
        {
            return n.intValue();
        }
        try
        {
            return Integer.valueOf(String.valueOf(v).trim());
        }
        catch (NumberFormatException ex)
        {
            return null;
        }
    }

    public int getIntValue(String key)
    {
        Integer i = getInteger(key);
        return i != null ? i : 0;
    }

    public Long getLong(String key)
    {
        Object v = get(key);
        if (v == null)
        {
            return null;
        }
        if (v instanceof Number n)
        {
            return n.longValue();
        }
        try
        {
            return Long.valueOf(String.valueOf(v).trim());
        }
        catch (NumberFormatException ex)
        {
            return null;
        }
    }

    public long getLongValue(String key)
    {
        return getLongValue(key, 0L);
    }

    public long getLongValue(String key, long defaultValue)
    {
        Long l = getLong(key);
        return l != null ? l : defaultValue;
    }

    public <T> T getObject(String key, Class<T> clazz)
    {
        Object v = get(key);
        return v == null ? null : JsonUtils.convertValue(v, clazz);
    }

    public Double getDouble(String key)
    {
        Object v = get(key);
        if (v == null)
        {
            return null;
        }
        if (v instanceof Number n)
        {
            return n.doubleValue();
        }
        try
        {
            return Double.valueOf(String.valueOf(v).trim());
        }
        catch (NumberFormatException ex)
        {
            return null;
        }
    }

    public double getDoubleValue(String key)
    {
        Double d = getDouble(key);
        return d != null ? d : 0.0;
    }

    public Boolean getBoolean(String key)
    {
        Object v = get(key);
        if (v == null)
        {
            return null;
        }
        if (v instanceof Boolean b)
        {
            return b;
        }
        return Boolean.valueOf(String.valueOf(v).trim());
    }

    public boolean getBooleanValue(String key)
    {
        Boolean b = getBoolean(key);
        return b != null && b;
    }

    public BigDecimal getBigDecimal(String key)
    {
        Object v = get(key);
        if (v == null)
        {
            return null;
        }
        if (v instanceof BigDecimal bd)
        {
            return bd;
        }
        try
        {
            return new BigDecimal(String.valueOf(v).trim());
        }
        catch (NumberFormatException ex)
        {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    public JsonMap getJsonMap(String key)
    {
        Object v = get(key);
        if (v == null)
        {
            return null;
        }
        if (v instanceof JsonMap jm)
        {
            return jm;
        }
        if (v instanceof Map<?, ?> m)
        {
            return new JsonMap((Map<String, ?>) m);
        }
        return null;
    }

    public JsonList getJsonList(String key)
    {
        Object v = get(key);
        if (v == null)
        {
            return null;
        }
        if (v instanceof JsonList jl)
        {
            return jl;
        }
        if (v instanceof Collection<?> c)
        {
            return new JsonList(c);
        }
        return null;
    }

    public <T> List<T> getList(String key, Class<T> elementType)
    {
        Object v = get(key);
        if (v == null)
        {
            return null;
        }
        return JsonUtils.convertList(v, elementType);
    }

    public String toJsonString()
    {
        return JsonUtils.toJsonString(this);
    }
}
