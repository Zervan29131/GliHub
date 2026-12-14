package com.glihub.framework.config;

import java.text.SimpleDateFormat;
import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import com.glihub.common.utils.json.JsonUtils;
import com.glihub.common.utils.json.SafeJsLongSerializer;
import tools.jackson.core.StreamWriteFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.module.SimpleModule;

/**
 * P2-02 Unifies Spring MVC HTTP Jackson 3 JsonMapper with JsonUtils & cross-language contract rules.
 */
@Configuration
public class JacksonContractConfig
{
    @Bean
    public JsonMapperBuilderCustomizer glihubJacksonContractCustomizer()
    {
        return builder -> {
            SimpleModule module = new SimpleModule("GliHubHttpContractModule");
            SafeJsLongSerializer safeLong = new SafeJsLongSerializer();
            module.addSerializer(Long.class, safeLong);
            module.addSerializer(Long.TYPE, safeLong);
            builder
                    .defaultTimeZone(JsonUtils.CHINA_TIMEZONE)
                    .defaultDateFormat(new SimpleDateFormat(JsonUtils.DATE_FORMAT_PATTERN))
                    .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                    .configure(SerializationFeature.FAIL_ON_EMPTY_BEANS, false)
                    .configure(StreamWriteFeature.WRITE_BIGDECIMAL_AS_PLAIN, true)
                    .addModule(module);
        };
    }
}
