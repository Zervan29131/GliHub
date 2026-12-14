package com.glihub.framework.config;

import java.nio.charset.StandardCharsets;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.data.redis.serializer.SerializationException;
import com.glihub.common.utils.json.JsonUtils;

/**
 * Pure UTF-8 Jackson 3 serializer for Valkey 9 / Redis (no Java binary serialization, no polymorphic type metadata).
 */
public class JacksonJsonRedisSerializer<T> implements RedisSerializer<T>
{
    private final Class<T> clazz;

    public JacksonJsonRedisSerializer(Class<T> clazz)
    {
        this.clazz = clazz;
    }

    @Override
    public byte[] serialize(T t) throws SerializationException
    {
        if (t == null)
        {
            return new byte[0];
        }
        try
        {
            return JsonUtils.toJsonBytes(t);
        }
        catch (Exception ex)
        {
            throw new SerializationException("Jackson Redis serialize failure", ex);
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public T deserialize(byte[] bytes) throws SerializationException
    {
        if (bytes == null || bytes.length == 0)
        {
            return null;
        }
        try
        {
            String str = new String(bytes, StandardCharsets.UTF_8);
            if (clazz == Object.class)
            {
                try
                {
                    return (T) JsonUtils.parse(str);
                }
                catch (Exception legacyScalar)
                {
                    return (T) str;
                }
            }
            return JsonUtils.parseObject(str, clazz);
        }
        catch (Exception ex)
        {
            throw new SerializationException("Jackson Redis deserialize failure", ex);
        }
    }
}
