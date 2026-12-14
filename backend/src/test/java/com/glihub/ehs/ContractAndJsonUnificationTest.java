package com.glihub.ehs;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.text.SimpleDateFormat;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import com.glihub.common.core.domain.entity.SysDictData;
import com.glihub.common.core.domain.model.LoginUser;
import com.glihub.common.core.redis.RedisCache;
import com.glihub.common.utils.json.JsonMap;
import com.glihub.common.utils.json.JsonUtils;
import com.glihub.ehs.engine.DeterministicSafetyEngine;
import com.glihub.ehs.security.OtaManifestSigner;

/**
 * P2-02 Cross-Language JSON Contract & Jackson 3 Unification Verification Suite.
 * Also exports live SpringDoc `/v3/api-docs` OpenAPI 3.1 contract to `../docs/contracts/openapi-v3.json`.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
public class ContractAndJsonUnificationTest
{
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private RedisCache redisCache;

    @Autowired
    private StringRedisTemplate stringRedisTemplate;

    @Test
    public void testFastjson2CompletelyRemovedFromClasspath()
    {
        assertThrows(ClassNotFoundException.class, () -> Class.forName("com.alibaba.fastjson2.JSON"));
        assertThrows(ClassNotFoundException.class, () -> Class.forName("com.alibaba.fastjson2.JSONObject"));
    }

    @Test
    public void testJsonFormattingBigDecimalSafeLongAndSafetyPrecisionUnchanged() throws Exception
    {
        // 1. Asia/Shanghai date pattern & plain BigDecimal
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        fmt.setTimeZone(JsonUtils.CHINA_TIMEZONE);
        Date ts = fmt.parse("2026-12-13 20:00:00");

        Map<String, Object> sample = new LinkedHashMap<>();
        sample.put("createdAt", ts);
        sample.put("smallId", 103L);
        sample.put("maxSafeJsId", 9_007_199_254_740_991L);
        sample.put("overflowJsId", 9_007_199_254_740_993L);
        sample.put("tntWeight", new BigDecimal("12500000.50"));

        String json = JsonUtils.toJsonString(sample);
        assertTrue(json.contains("\"createdAt\":\"2026-12-13 20:00:00\""), "Date must use yyyy-MM-dd HH:mm:ss: " + json);
        assertTrue(json.contains("\"smallId\":103"), "Standard Long <= 2^53-1 must remain JSON number");
        assertTrue(json.contains("\"maxSafeJsId\":9007199254740991"), "Max safe JS int remains JSON number");
        assertTrue(json.contains("\"overflowJsId\":\"9007199254740993\""), "Long > 2^53-1 MUST serialize as String");
        assertTrue(json.contains("\"tntWeight\":12500000.50"), "BigDecimal MUST serialize plain without E notation: " + json);

        JsonMap roundTrip = JsonUtils.parseObject(json);
        assertNotNull(roundTrip);
        assertEquals(9_007_199_254_740_993L, roundTrip.getLongValue("overflowJsId"));

        // 2. DeterministicSafetyEngine fidelity before/after Jackson 3 round-trip
        DeterministicSafetyEngine.EvaluatedOutcome tnt = DeterministicSafetyEngine.evaluateFromInputs(
                "TNT", Map.of("wf", 1200, "qf", 46000, "alpha", 0.04, "qtnt", 4520));
        String tntJson = JsonUtils.toJsonString(tnt.metrics());
        JsonMap parsedTnt = JsonUtils.parseObject(tntJson);
        assertEquals(tnt.metrics().get("wtnt"), parsedTnt.getString("wtnt"));
        assertEquals(tnt.metrics().get("r1"), parsedTnt.getString("r1"));
        assertEquals(tnt.metrics().get("r4"), parsedTnt.getString("r4"));
    }

    @Test
    public void testCanonicalJsonCrossLanguageParityAndPolymorphicDefense() throws Exception
    {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("Ed25519");
        KeyPair kp = kpg.generateKeyPair();
        String privB64 = Base64.getEncoder().encodeToString(kp.getPrivate().getEncoded());
        String pubB64 = Base64.getEncoder().encodeToString(kp.getPublic().getEncoded());

        JsonMap manifest = OtaManifestSigner.signManifest(
                "yolo26n.int8.onnx", "deadbeef".repeat(8), 2954624L,
                "3.0.1", 3, "glihub-ota-k1", "3.0.0", false, privB64);
        assertTrue(OtaManifestSigner.verifyManifest(manifest, pubB64));

        // Polymorphic gadget tokens must deserialize innocuously without type instantiation
        String gadgetPayload = "{\"@class\":\"java.net.InetSocketAddress\",\"@type\":\"com.sun.rowset.JdbcRowSetImpl\",\"safe\":42}";
        JsonMap parsed = JsonUtils.parseObject(gadgetPayload);
        assertNotNull(parsed);
        assertEquals(42, parsed.getIntValue("safe"));
        assertEquals("java.net.InetSocketAddress", parsed.getString("@class"));
    }

    @Test
    public void testValkeyLegacyCompatibilityAndControlledInvalidation()
    {
        String legacyKey = "p2_legacy_login_user_test";
        String dictKey = "p2_legacy_dict_test";
        String corruptKey = "p2_corrupt_user_test";
        try
        {
            // Simulate legacy UTF-8 JSON written before Fastjson2 removal (including extra unknown fields)
            String legacyJson = "{\"userId\":1,\"deptId\":103,\"token\":\"tok-p2\",\"username\":\"admin\","
                    + "\"legacyExtraFlag\":true,\"permissions\":[\"*:*:*\"],"
                    + "\"user\":{\"userId\":1,\"userName\":\"admin\",\"deptId\":103}}";
            stringRedisTemplate.opsForValue().set(legacyKey, legacyJson);

            LoginUser loaded = redisCache.getCacheObject(legacyKey, LoginUser.class);
            assertNotNull(loaded, "Jackson must read legacy UTF-8 LoginUser JSON smoothly");
            assertEquals(1L, loaded.getUserId());
            assertEquals("admin", loaded.getUsername());

            // Dict cache typed list read
            stringRedisTemplate.opsForValue().set(dictKey, "[{\"dictLabel\":\"高风险\",\"dictValue\":\"HIGH\"}]");
            List<SysDictData> dicts = redisCache.getCacheList(dictKey, SysDictData.class);
            assertNotNull(dicts);
            assertEquals(1, dicts.size());
            assertEquals("HIGH", dicts.get(0).getDictValue());

            // Controlled invalidation when corrupted non-JSON or incompatible type exists in cache
            stringRedisTemplate.opsForValue().set(corruptKey, "\"CORRUPT_SCALAR_NOT_OBJECT\"");
            LoginUser badLoaded = redisCache.getCacheObject(corruptKey, LoginUser.class);
            assertNull(badLoaded);
            assertFalse(Boolean.TRUE.equals(stringRedisTemplate.hasKey(corruptKey)),
                    "Corrupted/incompatible cache entry must be invalidated cleanly");
        }
        finally
        {
            stringRedisTemplate.delete(List.of(legacyKey, dictKey, corruptKey));
        }

        // Numeric string (e.g. math captcha "11") must preserve String type in Redis instead of becoming Integer
        String captchaKey = "p2_captcha_numeric_string_test";
        String plainStrKey = "p2_plain_string_test";
        String retryIntKey = "p2_retry_int_test";
        try
        {
            redisCache.setCacheObject(captchaKey, "11", 1, java.util.concurrent.TimeUnit.MINUTES);
            redisCache.setCacheObject(plainStrKey, "skin-blue", 1, java.util.concurrent.TimeUnit.MINUTES);
            redisCache.setCacheObject(retryIntKey, 3, 1, java.util.concurrent.TimeUnit.MINUTES);

            Object rawCaptcha = redisCache.getCacheObject(captchaKey);
            assertInstanceOf(String.class, rawCaptcha, "Numeric string '11' must deserialize back to String");
            assertEquals("11", rawCaptcha);
            assertEquals("11", redisCache.getCacheObject(captchaKey, String.class));
            assertEquals("skin-blue", redisCache.getCacheObject(plainStrKey, String.class));
            assertEquals(3, redisCache.getCacheObject(retryIntKey, Integer.class));
        }
        finally
        {
            stringRedisTemplate.delete(List.of(captchaKey, plainStrKey, retryIntKey));
        }
    }

    @Test
    @WithMockUser(username = "admin", roles = { "admin" })
    public void testUnifiedContractHeadersErrorTraceIdAndExportOpenApiSpec() throws Exception
    {
        // Unified error header + traceId propagation on unhandled/validation failure
        MvcResult errRes = mockMvc.perform(post("/ehs/tasks")
                        .header("X-Request-Id", "p2trace123456789")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Request-Id", "p2trace123456789"))
                .andExpect(header().string("X-Contract-Version", "3.0"))
                .andExpect(jsonPath("$.code").value(500))
                .andReturn();
        assertNotNull(JsonUtils.parseObject(errRes.getResponse().getContentAsString()));

        // Export real SpringDoc /v3/api-docs contract for deterministic frontend TS generation
        MvcResult docsRes = mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Contract-Version", "3.0"))
                .andExpect(jsonPath("$.openapi").value("3.1.0"))
                .andReturn();
        String rawSpec = docsRes.getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonMap specMap = JsonUtils.parseObject(rawSpec);
        assertNotNull(specMap);
        JsonMap paths = specMap.getJsonMap("paths");
        assertNotNull(paths);
        assertTrue(paths.containsKey("/ehs/evaluate/compute"));
        assertTrue(paths.containsKey("/ehs/vision/alerts"));
        assertTrue(paths.containsKey("/ehs/edge/alerts/batch"));
        assertTrue(paths.containsKey("/ehs/tasks"));
        assertTrue(paths.containsKey("/ehs/audit/logs"));

        // Ensure deterministic formatting of OpenAPI artifact
        Path contractPath = Paths.get("../docs/contracts/openapi-v3.json").toAbsolutePath().normalize();
        Files.createDirectories(contractPath.getParent());
        String pretty = JsonUtils.mapper().writerWithDefaultPrettyPrinter().writeValueAsString(specMap);
        Files.writeString(contractPath, pretty + "\n", StandardCharsets.UTF_8);
    }
}
