package com.glihub.common.utils.json;

import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;

/**
 * Prevents silent IEEE-754 precision loss in JavaScript/TypeScript clients for integers
 * exceeding +/-9,007,199,254,740,991 (2^53 - 1) while keeping standard 32-bit/small IDs numeric.
 */
public class SafeJsLongSerializer extends ValueSerializer<Long>
{
    public static final long MAX_SAFE_JS_INTEGER = 9_007_199_254_740_991L;

    @Override
    public void serialize(Long value, JsonGenerator gen, SerializationContext ctxt) throws JacksonException
    {
        if (value == null)
        {
            gen.writeNull();
            return;
        }
        long v = value.longValue();
        if (v > MAX_SAFE_JS_INTEGER || v < -MAX_SAFE_JS_INTEGER)
        {
            gen.writeString(Long.toString(v));
        }
        else
        {
            gen.writeNumber(v);
        }
    }
}
