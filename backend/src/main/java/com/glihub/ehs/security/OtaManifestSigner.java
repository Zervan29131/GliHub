package com.glihub.ehs.security;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import com.glihub.common.config.GliHubConfig;
import com.glihub.common.utils.json.JsonMap;
import com.glihub.common.utils.json.JsonUtils;

/**
 * Ed25519 版本化 OTA 模型清单签名读取与（可选运行时私钥）签发/验签器。
 * 生产签名私钥由维护者独立管理并可仅作离线预签（`<model>.ota.json`），绝不存入仓库。
 */
@Component
public class OtaManifestSigner
{
    private final String runtimeSigningPrivateKey;

    public OtaManifestSigner(@Value("${EDGE_OTA_SIGNING_PRIVATE_KEY:}") String runtimeSigningPrivateKey)
    {
        this.runtimeSigningPrivateKey = runtimeSigningPrivateKey;
    }

    public JsonMap loadOrSignManifest(
            Path modelPath,
            String sha256Hex,
            long sizeBytes,
            String modelVersion,
            int versionSeq,
            String keyId,
            boolean allowRollback)
    {
        try
        {
            Path sidecar = Path.of(modelPath.toAbsolutePath() + ".ota.json");
            if (Files.exists(sidecar))
            {
                JsonMap existing = JsonUtils.parseObject(Files.readString(sidecar, StandardCharsets.UTF_8));
                if (existing != null
                        && sha256Hex.equalsIgnoreCase(existing.getString("sha256"))
                        && existing.getString("signature_b64") != null
                        && !existing.getString("signature_b64").isBlank())
                {
                    String pubKeyCfg = GliHubConfig.getEdgeOtaPublicKey();
                    if (pubKeyCfg != null && !pubKeyCfg.isBlank())
                    {
                        if (!verifyManifest(existing, pubKeyCfg))
                        {
                            throw new SecurityException("预签 OTA 清单 Ed25519 验签失败: " + sidecar.getFileName());
                        }
                    }
                    return existing;
                }
            }

            if (runtimeSigningPrivateKey == null || runtimeSigningPrivateKey.isBlank())
            {
                throw new IllegalStateException(
                        "未找到有效的预签清单 `" + modelPath.getFileName() + ".ota.json`，"
                                + "且未配置运行时签名密钥 EDGE_OTA_SIGNING_PRIVATE_KEY；"
                                + "请由维护者使用 `python3 scripts/glihub_cli.py ota-sign` 离线签发后再下发 OTA。"
                );
            }

            return signManifest(
                    modelPath.getFileName().toString(),
                    sha256Hex,
                    sizeBytes,
                    modelVersion != null && !modelVersion.isBlank() ? modelVersion : "3.0.1",
                    versionSeq > 0 ? versionSeq : 1,
                    keyId != null && !keyId.isBlank() ? keyId : "glihub-ota-k1",
                    "3.0.0",
                    allowRollback,
                    runtimeSigningPrivateKey
            );
        }
        catch (RuntimeException ex)
        {
            throw ex;
        }
        catch (Exception ex)
        {
            throw new IllegalStateException("加载或签发 OTA Ed25519 清单失败: " + ex.getMessage(), ex);
        }
    }

    public static JsonMap signManifest(
            String fileName,
            String sha256Hex,
            long sizeBytes,
            String modelVersion,
            int versionSeq,
            String keyId,
            String minRuntimeVersion,
            boolean allowRollback,
            String privateKeyPemOrB64) throws Exception
    {
        Map<String, Object> sorted = new TreeMap<>();
        sorted.put("allow_rollback", allowRollback);
        sorted.put("file", fileName);
        sorted.put("format", "onnx");
        sorted.put("key_id", keyId);
        sorted.put("min_runtime_version", minRuntimeVersion);
        sorted.put("model_version", modelVersion);
        sorted.put("sha256", sha256Hex);
        sorted.put("signature_alg", "Ed25519");
        sorted.put("size_bytes", sizeBytes);
        sorted.put("version_seq", versionSeq);

        byte[] canonical = JsonUtils.toCanonicalJsonBytes(sorted, true);
        PrivateKey priv = parseEd25519PrivateKey(privateKeyPemOrB64);
        Signature sig = Signature.getInstance("Ed25519");
        sig.initSign(priv);
        sig.update(canonical);
        String sigB64 = Base64.getEncoder().encodeToString(sig.sign());

        JsonMap manifest = new JsonMap(sorted);
        manifest.put("signature_b64", sigB64);
        return manifest;
    }

    public static boolean verifyManifest(Map<String, Object> manifest, String publicKeyPemOrB64) throws Exception
    {
        if (manifest == null || manifest.get("signature_b64") == null)
        {
            return false;
        }
        String sigB64 = String.valueOf(manifest.get("signature_b64"));
        Map<String, Object> sorted = new TreeMap<>();
        for (Map.Entry<String, Object> e : manifest.entrySet())
        {
            if (!"signature_b64".equals(e.getKey()))
            {
                sorted.put(e.getKey(), e.getValue());
            }
        }
        byte[] canonical = JsonUtils.toCanonicalJsonBytes(sorted, true);
        PublicKey pub = parseEd25519PublicKey(publicKeyPemOrB64);
        Signature sig = Signature.getInstance("Ed25519");
        sig.initVerify(pub);
        sig.update(canonical);
        return sig.verify(Base64.getDecoder().decode(sigB64));
    }

    private static PrivateKey parseEd25519PrivateKey(String raw) throws Exception
    {
        byte[] der = decodeKeyBytes(raw);
        return KeyFactory.getInstance("Ed25519").generatePrivate(new PKCS8EncodedKeySpec(der));
    }

    private static PublicKey parseEd25519PublicKey(String raw) throws Exception
    {
        byte[] der = decodeKeyBytes(raw);
        return KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(der));
    }

    private static byte[] decodeKeyBytes(String raw)
    {
        String cleaned = raw.replaceAll("-----BEGIN [^-]+-----", "")
                .replaceAll("-----END [^-]+-----", "")
                .replaceAll("\\s+", "");
        return Base64.getDecoder().decode(cleaned);
    }
}
