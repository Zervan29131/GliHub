package com.glihub.common.config;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "glihub")
public class GliHubConfig
{
    private static volatile GliHubConfig instance = new GliHubConfig();

    private String name;
    private String version;
    private String copyrightYear;

    private String profile = "../data/uploads";
    private boolean addressEnabled;
    private String captchaType = "math";
    private String aiServiceUrl = "http://127.0.0.1:8090";
    private String aiOutputDir = "../ai-service/outputs";
    private String sampleImageDir = "../../yolov5target-main/data/images";
    private String modelsDir = "../data/models";
    private String edgeSnapsDir = "../data/edge_snaps";
    private String edgeSharedToken = "";
    private String edgeMasterKey = "";
    private String edgeOtaPublicKey = "";
    private int aiTimeoutMs = 35000;

    public GliHubConfig()
    {
        GliHubConfig.instance = this;
    }

    public static GliHubConfig getInstance() { return instance; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getVersion() { return version; }
    public void setVersion(String version) { this.version = version; }

    public String getCopyrightYear() { return copyrightYear; }
    public void setCopyrightYear(String copyrightYear) { this.copyrightYear = copyrightYear; }

    public static String getProfile() { return instance.profile; }
    public void setProfile(String profile) { this.profile = profile; }

    public static boolean isAddressEnabled() { return instance.addressEnabled; }
    public void setAddressEnabled(boolean addressEnabled) { this.addressEnabled = addressEnabled; }

    public static String getCaptchaType() { return instance.captchaType; }
    public void setCaptchaType(String captchaType) { this.captchaType = captchaType; }

    public static String getAiServiceUrl() { return instance.aiServiceUrl; }
    public void setAiServiceUrl(String aiServiceUrl) { this.aiServiceUrl = aiServiceUrl; }

    public static String getAiOutputDir() { return resolveExistingDir(instance.aiOutputDir, "./ai-service/outputs", "../ai-service/outputs"); }
    public void setAiOutputDir(String aiOutputDir) { this.aiOutputDir = aiOutputDir; }

    public static String getSampleImageDir()
    {
        return resolveExistingDir(
                instance.sampleImageDir,
                "./yolov5target-main/data/images",
                "../yolov5target-main/data/images",
                "../../yolov5target-main/data/images",
                "./data/calib_samples",
                "../data/calib_samples"
        );
    }
    public void setSampleImageDir(String sampleImageDir) { this.sampleImageDir = sampleImageDir; }

    public static String getModelsDir() { return resolveExistingDir(instance.modelsDir, "./data/models", "../data/models"); }
    public void setModelsDir(String modelsDir) { this.modelsDir = modelsDir; }

    public static String getEdgeSnapsDir() { return instance.edgeSnapsDir; }
    public void setEdgeSnapsDir(String edgeSnapsDir) { this.edgeSnapsDir = edgeSnapsDir; }

    public static String getEdgeSharedToken() { return instance.edgeSharedToken; }
    public void setEdgeSharedToken(String edgeSharedToken) { this.edgeSharedToken = edgeSharedToken; }

    public static String getEdgeMasterKey() { return instance.edgeMasterKey; }
    public void setEdgeMasterKey(String edgeMasterKey) { this.edgeMasterKey = edgeMasterKey; }

    public static String getEdgeOtaPublicKey() { return instance.edgeOtaPublicKey; }
    public void setEdgeOtaPublicKey(String edgeOtaPublicKey) { this.edgeOtaPublicKey = edgeOtaPublicKey; }

    public static int getAiTimeoutMs() { return instance.aiTimeoutMs; }
    public void setAiTimeoutMs(int aiTimeoutMs) { this.aiTimeoutMs = aiTimeoutMs; }

    public static String getImportPath() { return getProfile() + "/import"; }
    public static String getAvatarPath() { return getProfile() + "/avatar"; }
    public static String getDownloadPath() { return getProfile() + "/download/"; }
    public static String getUploadPath() { return getProfile() + "/upload"; }

    /**
     * 解析示例图像文件：优先精确相对路径，其次在 calib_samples/ 等回退目录匹配同名或 calib_*_<basename> 样本。
     */
    public static java.io.File resolveSampleImageFile(String sampleRel)
    {
        Path baseDir = Paths.get(getSampleImageDir()).toAbsolutePath().normalize();
        java.io.File exact = new java.io.File(baseDir.toFile(), sampleRel).getAbsoluteFile();
        if (exact.exists() && exact.isFile())
        {
            return exact;
        }
        Path relPath = Paths.get(sampleRel).getFileName();
        if (relPath != null)
        {
            String baseName = relPath.toString();
            java.io.File direct = new java.io.File(baseDir.toFile(), baseName).getAbsoluteFile();
            if (direct.exists() && direct.isFile())
            {
                return direct;
            }
            if (Files.isDirectory(baseDir))
            {
                String suffix = "_" + baseName;
                try (java.util.stream.Stream<Path> walk = Files.list(baseDir))
                {
                    java.util.Optional<Path> matched = walk
                            .filter(Files::isRegularFile)
                            .filter(p -> p.getFileName().toString().endsWith(suffix))
                            .sorted(java.util.Comparator.comparing(p -> p.getFileName().toString()))
                            .findFirst();
                    if (matched.isPresent())
                    {
                        return matched.get().toAbsolutePath().toFile();
                    }
                }
                catch (java.io.IOException ignored)
                {
                }
            }
        }
        return exact;
    }

    private static String resolveExistingDir(String configured, String... fallbacks)
    {
        if (configured != null && Files.exists(Paths.get(configured)))
        {
            return configured;
        }
        for (String fb : fallbacks)
        {
            Path p = Paths.get(fb);
            if (Files.exists(p))
            {
                return fb;
            }
        }
        return configured;
    }
}
