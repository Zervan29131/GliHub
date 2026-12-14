package com.glihub.common.utils.json;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Lightweight ArrayList-backed JSON array adapter over Jackson 3.
 */
public class JsonList extends ArrayList<Object>
{
    private static final long serialVersionUID = 1L;

    public JsonList()
    {
        super();
    }

    public JsonList(Collection<?> collection)
    {
        super();
        if (collection != null)
        {
            addAll(collection);
        }
    }

    @SuppressWarnings("unchecked")
    public JsonMap getJsonMap(int index)
    {
        Object v = get(index);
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

    public String getString(int index)
    {
        Object v = get(index);
        return v == null ? null : String.valueOf(v);
    }

    public <T> List<T> toJavaList(Class<T> clazz)
    {
        return JsonUtils.convertList(this, clazz);
    }

    public String toJsonString()
    {
        return JsonUtils.toJsonString(this);
    }
}
