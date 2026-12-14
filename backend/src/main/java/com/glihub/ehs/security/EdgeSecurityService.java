package com.glihub.ehs.security;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import com.glihub.common.config.GliHubConfig;
import com.glihub.common.core.redis.RedisCache;

/**
 * GliHub 3.0 边缘节点每设备独立身份、HMAC-SHA256 签名认证、防重放与凭据轮换/吊销服务。
 */
@Service
public class EdgeSecurityService
{
    public static final String HDR_NODE = "X-Edge-Node";
    public static final String HDR_CRED_ID = "X-Edge-Credential-Id";
    public static final String HDR_TS = "X-Edge-Timestamp";
    public static final String HDR_NONCE = "X-Edge-Nonce";
    public static final String HDR_SIG = "X-Edge-Signature";
    public static final String HDR_BOOTSTRAP = "X-Edge-Bootstrap-Token";

    private static final long MAX_CLOCK_SKEW_SEC = 300L;
    private static final long NONCE_TTL_SEC = 600L;
    private static final SecureRandom RNG = new SecureRandom();

    private final JdbcTemplate jdbc;
    private final RedisCache redisCache;
    private final String tokenSecret;
    private final ConcurrentHashMap<String, Long> localNonceCache = new ConcurrentHashMap<>();

    public EdgeSecurityService(
            JdbcTemplate jdbc,
            ObjectProvider<RedisCache> redisCacheProvider,
            @Value("${token.secret:glihub-ephemeral-dev-fallback-key-2026}") String tokenSecret)
    {
        this.jdbc = jdbc;
        this.redisCache = redisCacheProvider != null ? redisCacheProvider.getIfAvailable() : null;
        this.tokenSecret = tokenSecret;
    }

    public record EdgeAuthResult(boolean authenticated, int httpStatus, String errorCode, String message, String nodeCode)
    {
        public static EdgeAuthResult ok(String nodeCode)
        {
            return new EdgeAuthResult(true, 200, "OK", "Authenticated", nodeCode);
        }

        public static EdgeAuthResult fail(int status, String code, String message)
        {
            return new EdgeAuthResult(false, status, code, message, null);
        }
    }

    /**
     * 为指定边缘设备签发唯一设备身份与独立 HMAC 密钥（AES-256-GCM 密文落库，明文密钥仅返回一次）。
     */
    public Map<String, Object> provisionNodeCredential(String nodeCode, String nodeName, int ttlDays)
    {
        if (nodeCode == null || nodeCode.isBlank() || !nodeCode.matches("^[a-zA-Z0-9._-]{2,64}$"))
        {
            throw new IllegalArgumentException("非法边缘设备编号 nodeCode: " + nodeCode);
        }
        String deviceId = "dev-" + nodeCode;
        String credId = "cred-" + randomHex(8);
        String plainSecret = randomHex(32);
        String encrypted = encryptSecret(plainSecret);
        int days = ttlDays > 0 ? ttlDays : 90;
        Timestamp expiresAt = Timestamp.from(Instant.now().plus(days, ChronoUnit.DAYS));

        jdbc.update(
                """
                INSERT INTO ehs_edge_node (
                    node_code, node_name, device_id, credential_id, secret_ciphertext,
                    credential_version, credential_expires_at, auth_status, online_status
                ) VALUES (?, ?, ?, ?, ?, 1, ?, 'ACTIVE', 'OFFLINE')
                ON CONFLICT (node_code) DO UPDATE SET
                    node_name = COALESCE(NULLIF(EXCLUDED.node_name, ''), ehs_edge_node.node_name),
                    device_id = COALESCE(ehs_edge_node.device_id, EXCLUDED.device_id),
                    credential_id = EXCLUDED.credential_id,
                    secret_ciphertext = EXCLUDED.secret_ciphertext,
                    credential_version = ehs_edge_node.credential_version + 1,
                    credential_expires_at = EXCLUDED.credential_expires_at,
                    auth_status = 'ACTIVE',
                    bootstrap_token_hash = NULL,
                    bootstrap_expires_at = NULL
                """,
                nodeCode, (nodeName != null && !nodeName.isBlank() ? nodeName : nodeCode),
                deviceId, credId, encrypted, expiresAt
        );

        Integer ver = jdbc.queryForObject(
                "SELECT credential_version FROM ehs_edge_node WHERE node_code = ?", Integer.class, nodeCode
        );
        Map<String, Object> out = new HashMap<>();
        out.put("nodeCode", nodeCode);
        out.put("deviceId", deviceId);
        out.put("credentialId", credId);
        out.put("deviceSecret", plainSecret);
        out.put("credentialVersion", ver != null ? ver : 1);
        out.put("authStatus", "ACTIVE");
        out.put("expiresAt", expiresAt.toInstant().toString());
        return out;
    }

    /**
     * 生成一次性 15 分钟引导注册 Token（仅存储 SHA-256 哈希）。
     */
    public Map<String, Object> issueBootstrapToken(String nodeCode, String nodeName)
    {
        if (nodeCode == null || nodeCode.isBlank() || !nodeCode.matches("^[a-zA-Z0-9._-]{2,64}$"))
        {
            throw new IllegalArgumentException("非法 nodeCode: " + nodeCode);
        }
        String rawToken = "boot-" + randomHex(24);
        String tokenHash = sha256Hex(rawToken.getBytes(StandardCharsets.UTF_8));
        Timestamp exp = Timestamp.from(Instant.now().plus(15, ChronoUnit.MINUTES));
        String deviceId = "dev-" + nodeCode;

        jdbc.update(
                """
                INSERT INTO ehs_edge_node (node_code, node_name, device_id, auth_status, bootstrap_token_hash, bootstrap_expires_at, online_status)
                VALUES (?, ?, ?, 'UNPROVISIONED', ?, ?, 'OFFLINE')
                ON CONFLICT (node_code) DO UPDATE SET
                    bootstrap_token_hash = EXCLUDED.bootstrap_token_hash,
                    bootstrap_expires_at = EXCLUDED.bootstrap_expires_at
                """,
                nodeCode, (nodeName != null && !nodeName.isBlank() ? nodeName : nodeCode), deviceId, tokenHash, exp
        );
        return Map.of(
                "nodeCode", nodeCode,
                "bootstrapToken", rawToken,
                "expiresAt", exp.toInstant().toString()
        );
    }

    /**
     * 一次性引导兑换为每设备独立 HMAC 凭据。
     */
    public Map<String, Object> enrollWithBootstrapToken(String nodeCode, String bootstrapToken)
    {
        if (nodeCode == null || bootstrapToken == null || bootstrapToken.isBlank())
        {
            throw new SecurityException("缺少 nodeCode 或 bootstrapToken");
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT node_name, auth_status, bootstrap_token_hash, bootstrap_expires_at FROM ehs_edge_node WHERE node_code = ?",
                nodeCode
        );
        if (rows.isEmpty())
        {
            throw new SecurityException("未知边缘设备: " + nodeCode);
        }
        Map<String, Object> r = rows.get(0);
        String authStatus = String.valueOf(r.getOrDefault("auth_status", ""));
        if ("DISABLED".equalsIgnoreCase(authStatus) || "REVOKED".equalsIgnoreCase(authStatus))
        {
            throw new SecurityException("设备已被禁用或吊销，拒绝引导注册");
        }
        String storedHash = r.get("bootstrap_token_hash") != null ? String.valueOf(r.get("bootstrap_token_hash")) : "";
        Timestamp exp = (Timestamp) r.get("bootstrap_expires_at");
        String providedHash = sha256Hex(bootstrapToken.getBytes(StandardCharsets.UTF_8));
        if (storedHash.isEmpty() || exp == null || exp.toInstant().isBefore(Instant.now())
                || !MessageDigest.isEqual(storedHash.getBytes(StandardCharsets.UTF_8), providedHash.getBytes(StandardCharsets.UTF_8)))
        {
            throw new SecurityException("一次性引导 Token 无效或已过期");
        }
        String nodeName = String.valueOf(r.getOrDefault("node_name", nodeCode));
        return provisionNodeCredential(nodeCode, nodeName, 90);
    }

    public Map<String, Object> rotateCredential(String nodeCode, int ttlDays)
    {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT node_name, auth_status FROM ehs_edge_node WHERE node_code = ?", nodeCode
        );
        if (rows.isEmpty())
        {
            throw new IllegalArgumentException("边缘设备不存在: " + nodeCode);
        }
        if ("REVOKED".equalsIgnoreCase(String.valueOf(rows.get(0).get("auth_status"))))
        {
            throw new IllegalStateException("已永久吊销的设备不允许直接轮换凭据，请先恢复或重新签发");
        }
        return provisionNodeCredential(nodeCode, String.valueOf(rows.get(0).get("node_name")), ttlDays);
    }

    public Map<String, Object> updateNodeAuthStatus(String nodeCode, String status)
    {
        String normalized = status == null ? "" : status.trim().toUpperCase();
        if (!List.of("ACTIVE", "DISABLED", "REVOKED").contains(normalized))
        {
            throw new IllegalArgumentException("非法设备状态，仅允许 ACTIVE / DISABLED / REVOKED");
        }
        int updated = jdbc.update(
                """
                UPDATE ehs_edge_node
                SET auth_status = ?,
                    secret_ciphertext = CASE WHEN ? = 'REVOKED' THEN NULL ELSE secret_ciphertext END,
                    credential_id = CASE WHEN ? = 'REVOKED' THEN NULL ELSE credential_id END
                WHERE node_code = ?
                """,
                normalized, normalized, normalized, nodeCode
        );
        if (updated == 0)
        {
            throw new IllegalArgumentException("边缘设备不存在: " + nodeCode);
        }
        return Map.of("nodeCode", nodeCode, "authStatus", normalized);
    }

    /**
     * 校验每设备 HMAC-SHA256 签名、时间戳窗（±300s）与 Nonce 防重放。
     */
    public EdgeAuthResult authenticateEdgeRequest(HttpServletRequest request, byte[] rawBody, String expectedNodeCode)
    {
        String nodeCode = request.getHeader(HDR_NODE);
        String credId = request.getHeader(HDR_CRED_ID);
        String tsHeader = request.getHeader(HDR_TS);
        String nonce = request.getHeader(HDR_NONCE);
        String sigHex = request.getHeader(HDR_SIG);

        if (isBlank(nodeCode) || isBlank(credId) || isBlank(tsHeader) || isBlank(nonce) || isBlank(sigHex))
        {
            return EdgeAuthResult.fail(401, "EDGE_AUTH_HEADER_MISSING", "缺少每设备认证请求头（X-Edge-Node / Credential-Id / Timestamp / Nonce / Signature）");
        }
        if (expectedNodeCode != null && !expectedNodeCode.isBlank() && !nodeCode.equals(expectedNodeCode))
        {
            return EdgeAuthResult.fail(403, "EDGE_NODE_MISMATCH", "签名设备身份与请求目标 nodeCode 不一致");
        }
        if (!nonce.matches("^[a-zA-Z0-9_-]{8,96}$"))
        {
            return EdgeAuthResult.fail(401, "EDGE_INVALID_NONCE", "Nonce 格式非法");
        }

        long reqTs;
        try
        {
            reqTs = Long.parseLong(tsHeader.trim());
        }
        catch (NumberFormatException ex)
        {
            return EdgeAuthResult.fail(401, "EDGE_INVALID_TIMESTAMP", "时间戳格式非法");
        }
        long nowSec = Instant.now().getEpochSecond();
        if (Math.abs(nowSec - reqTs) > MAX_CLOCK_SKEW_SEC)
        {
            return EdgeAuthResult.fail(401, "EDGE_TIMESTAMP_EXPIRED", "请求时间戳超出允许窗口 (±300s)");
        }

        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT credential_id, secret_ciphertext, auth_status, credential_expires_at FROM ehs_edge_node WHERE node_code = ?",
                nodeCode
        );
        if (rows.isEmpty())
        {
            return EdgeAuthResult.fail(401, "EDGE_UNKNOWN_NODE", "未注册的边缘设备");
        }
        Map<String, Object> node = rows.get(0);
        String status = String.valueOf(node.getOrDefault("auth_status", "UNPROVISIONED"));
        if ("DISABLED".equalsIgnoreCase(status) || "REVOKED".equalsIgnoreCase(status))
        {
            return EdgeAuthResult.fail(403, "EDGE_NODE_" + status.toUpperCase(), "边缘设备凭据已被" + status);
        }
        if (!"ACTIVE".equalsIgnoreCase(status))
        {
            return EdgeAuthResult.fail(401, "EDGE_UNPROVISIONED", "边缘设备尚未完成独立凭据签发");
        }

        String storedCredId = node.get("credential_id") != null ? String.valueOf(node.get("credential_id")) : "";
        String cipherText = node.get("secret_ciphertext") != null ? String.valueOf(node.get("secret_ciphertext")) : "";
        Timestamp expAt = (Timestamp) node.get("credential_expires_at");
        if (!storedCredId.equals(credId) || cipherText.isEmpty())
        {
            return EdgeAuthResult.fail(401, "EDGE_CREDENTIAL_INVALID", "设备凭据 ID 已轮换或无效");
        }
        if (expAt != null && expAt.toInstant().isBefore(Instant.now()))
        {
            return EdgeAuthResult.fail(401, "EDGE_CREDENTIAL_EXPIRED", "设备凭据已过期，请重新签发或轮换");
        }

        String deviceSecret;
        try
        {
            deviceSecret = decryptSecret(cipherText);
        }
        catch (Exception ex)
        {
            return EdgeAuthResult.fail(401, "EDGE_SECRET_DECRYPT_ERROR", "服务端密钥无法解密该设备凭据");
        }

        byte[] bodyBytes = rawBody != null ? rawBody : new byte[0];
        String canonical = buildCanonicalString(
                nodeCode, credId, tsHeader.trim(), nonce,
                request.getMethod(), request.getRequestURI(), sha256Hex(bodyBytes)
        );
        String expectedSig = hmacSha256Hex(deviceSecret, canonical);
        if (!MessageDigest.isEqual(
                expectedSig.getBytes(StandardCharsets.UTF_8),
                sigHex.trim().toLowerCase().getBytes(StandardCharsets.UTF_8)))
        {
            return EdgeAuthResult.fail(401, "EDGE_SIGNATURE_INVALID", "HMAC-SHA256 签名校验失败");
        }

        // 仅在签名验证通过后消耗 Nonce，防止未认证攻击者污染合法 Nonce 槽位
        if (!consumeNonceOnce(nodeCode, nonce, nowSec))
        {
            return EdgeAuthResult.fail(409, "EDGE_REPLAY_DETECTED", "检测到重复 Nonce 重放请求");
        }
        return EdgeAuthResult.ok(nodeCode);
    }

    public static String buildCanonicalString(
            String nodeCode, String credId, String ts, String nonce, String method, String uri, String bodySha256Hex)
    {
        return String.join("\n", nodeCode, credId, ts, nonce, method.toUpperCase(), uri, bodySha256Hex);
    }

    public static String hmacSha256Hex(String secret, String message)
    {
        try
        {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] dig = mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
            return toHex(dig);
        }
        catch (Exception ex)
        {
            throw new IllegalStateException("HMAC-SHA256 error", ex);
        }
    }

    public static String sha256Hex(byte[] data)
    {
        try
        {
            return toHex(MessageDigest.getInstance("SHA-256").digest(data));
        }
        catch (Exception ex)
        {
            throw new IllegalStateException("SHA-256 error", ex);
        }
    }

    private boolean consumeNonceOnce(String nodeCode, String nonce, long nowSec)
    {
        String key = "edge:nonce:" + nodeCode + ":" + nonce;
        try
        {
            if (redisCache != null && redisCache.getRedisTemplate() != null)
            {
                Boolean ok = redisCache.setCacheObjectIfAbsent(key, "1", NONCE_TTL_SEC, TimeUnit.SECONDS);
                if (Boolean.FALSE.equals(ok))
                {
                    return false;
                }
                if (Boolean.TRUE.equals(ok))
                {
                    return true;
                }
            }
        }
        catch (Exception ignored)
        {
            // Fall through to process-local bounded replay table when Redis is temporarily unavailable
        }
        if (localNonceCache.size() > 10_000)
        {
            Iterator<Map.Entry<String, Long>> it = localNonceCache.entrySet().iterator();
            while (it.hasNext())
            {
                if (it.next().getValue() < nowSec)
                {
                    it.remove();
                }
            }
        }
        Long prev = localNonceCache.putIfAbsent(key, nowSec + NONCE_TTL_SEC);
        return prev == null;
    }

    private byte[] deriveMasterAesKey()
    {
        try
        {
            String seed = !isBlank(GliHubConfig.getEdgeMasterKey()) ? GliHubConfig.getEdgeMasterKey() : tokenSecret;
            return MessageDigest.getInstance("SHA-256").digest(("glihub-edge-master:" + seed).getBytes(StandardCharsets.UTF_8));
        }
        catch (Exception ex)
        {
            throw new IllegalStateException("Master key derivation error", ex);
        }
    }

    private String encryptSecret(String plainSecret)
    {
        try
        {
            byte[] iv = new byte[12];
            RNG.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(deriveMasterAesKey(), "AES"), new GCMParameterSpec(128, iv));
            byte[] ct = cipher.doFinal(plainSecret.getBytes(StandardCharsets.UTF_8));
            ByteBuffer bb = ByteBuffer.allocate(iv.length + ct.length);
            bb.put(iv);
            bb.put(ct);
            return "v1:" + Base64.getEncoder().encodeToString(bb.array());
        }
        catch (Exception ex)
        {
            throw new IllegalStateException("Encrypt edge device secret failed", ex);
        }
    }

    private String decryptSecret(String stored) throws Exception
    {
        if (stored == null || !stored.startsWith("v1:"))
        {
            throw new IllegalArgumentException("Unsupported secret ciphertext format");
        }
        byte[] all = Base64.getDecoder().decode(stored.substring(3));
        byte[] iv = new byte[12];
        byte[] ct = new byte[all.length - 12];
        System.arraycopy(all, 0, iv, 0, 12);
        System.arraycopy(all, 12, ct, 0, ct.length);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(deriveMasterAesKey(), "AES"), new GCMParameterSpec(128, iv));
        return new String(cipher.doFinal(ct), StandardCharsets.UTF_8);
    }

    private static String randomHex(int numBytes)
    {
        byte[] buf = new byte[numBytes];
        RNG.nextBytes(buf);
        return toHex(buf);
    }

    private static String toHex(byte[] bytes)
    {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes)
        {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    private static boolean isBlank(String s)
    {
        return s == null || s.isBlank();
    }
}
