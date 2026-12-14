package com.glihub.common.utils.poi;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.util.IOUtils;
import com.glihub.common.exception.UtilException;

/**
 * Office 文件及 OOXML/ZIP 安全校验器（防御 ZIP Bomb、CVE-2025-31672 重复 ZIP Entry、
 * 路径穿越 Entry 及伪装文本/脚本上传）。
 */
public final class OfficeFileSecurityValidator
{
    public static final long DEFAULT_MAX_COMPRESSED_BYTES = 10L * 1024 * 1024;
    public static final long DEFAULT_MAX_UNCOMPRESSED_BYTES = 64L * 1024 * 1024;
    public static final long DEFAULT_MAX_ENTRY_BYTES = 32L * 1024 * 1024;
    public static final int DEFAULT_MAX_ENTRY_COUNT = 1000;
    public static final double DEFAULT_MIN_INFLATE_RATIO = 0.01d;

    private static final byte[] ZIP_MAGIC = { 0x50, 0x4B, 0x03, 0x04 };
    private static final byte[] OLE2_MAGIC = { (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1 };

    static
    {
        configurePoiGlobalLimits();
    }

    private OfficeFileSecurityValidator()
    {
    }

    public static void configurePoiGlobalLimits()
    {
        ZipSecureFile.setMinInflateRatio(DEFAULT_MIN_INFLATE_RATIO);
        ZipSecureFile.setMaxEntrySize(DEFAULT_MAX_ENTRY_BYTES);
        ZipSecureFile.setMaxTextSize(10L * 1024 * 1024);
        ZipSecureFile.setMaxFileCount(DEFAULT_MAX_ENTRY_COUNT);
        IOUtils.setByteArrayMaxOverride((int) DEFAULT_MAX_ENTRY_BYTES);
    }

    public static byte[] validateAndReadOfficeStream(InputStream is, long maxCompressedBytes) throws IOException
    {
        if (is == null)
        {
            throw new UtilException("导入文件流不能为空");
        }
        long limit = maxCompressedBytes > 0 ? maxCompressedBytes : DEFAULT_MAX_COMPRESSED_BYTES;
        byte[] raw = readBounded(is, limit);
        if (raw.length < 8)
        {
            throw new UtilException("非法 Office 文件：内容过短或文件已损坏");
        }
        if (startsWith(raw, ZIP_MAGIC))
        {
            validateOoxmlZipArchive(raw);
            return raw;
        }
        if (startsWith(raw, OLE2_MAGIC))
        {
            return raw;
        }
        throw new UtilException("非法 Office 文件魔数：仅支持 .xls (OLE2) 或 .xlsx (OOXML)");
    }

    private static byte[] readBounded(InputStream is, long maxBytes) throws IOException
    {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        long total = 0L;
        int n;
        while ((n = is.read(buf)) != -1)
        {
            total += n;
            if (total > maxBytes)
            {
                throw new UtilException("上传 Office 文件大小超出安全上限 (" + (maxBytes / (1024 * 1024)) + " MB)");
            }
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static void validateOoxmlZipArchive(byte[] zipBytes) throws IOException
    {
        configurePoiGlobalLimits();
        Set<String> seenEntries = new HashSet<>();
        long totalUncompressed = 0L;
        int entryCount = 0;
        byte[] buf = new byte[8192];

        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes)))
        {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null)
            {
                entryCount++;
                if (entryCount > DEFAULT_MAX_ENTRY_COUNT)
                {
                    throw new UtilException("OOXML 压缩包条目数超出上限 (" + DEFAULT_MAX_ENTRY_COUNT + ")");
                }
                String name = entry.getName();
                if (name == null || name.isEmpty())
                {
                    throw new UtilException("OOXML 存在空文件名条目");
                }
                String normalized = name.replace('\\', '/');
                if (normalized.startsWith("/") || normalized.contains("..") || normalized.contains(":"))
                {
                    throw new UtilException("OOXML 包含非法路径穿越条目: " + name);
                }
                if (!seenEntries.add(normalized))
                {
                    throw new UtilException("检测到重复 ZIP 条目（疑似 CVE-2025-31672 恶意构造）: " + name);
                }

                long entryBytes = 0L;
                int n;
                while ((n = zis.read(buf)) != -1)
                {
                    entryBytes += n;
                    totalUncompressed += n;
                    if (entryBytes > DEFAULT_MAX_ENTRY_BYTES)
                    {
                        throw new UtilException("OOXML 单条目解压体积超出安全上限 (" + (DEFAULT_MAX_ENTRY_BYTES / (1024 * 1024)) + " MB)");
                    }
                    if (totalUncompressed > DEFAULT_MAX_UNCOMPRESSED_BYTES)
                    {
                        throw new UtilException("OOXML 总解压体积超出安全上限，疑似 ZIP Bomb 攻击");
                    }
                    if (totalUncompressed > 1024L * 1024L && ((double) zipBytes.length / (double) totalUncompressed) < DEFAULT_MIN_INFLATE_RATIO)
                    {
                        throw new UtilException("OOXML 压缩膨胀率异常，拒绝解析疑似 ZIP Bomb 文件");
                    }
                }
                zis.closeEntry();
            }
        }
        if (entryCount == 0)
        {
            throw new UtilException("OOXML 压缩包无有效条目");
        }
        if (totalUncompressed > 0 && totalUncompressed > 256L * 1024L
                && ((double) zipBytes.length / (double) totalUncompressed) < DEFAULT_MIN_INFLATE_RATIO)
        {
            throw new UtilException("OOXML 压缩比超出安全阈值 (minInflateRatio=" + DEFAULT_MIN_INFLATE_RATIO + ")");
        }
    }

    private static boolean startsWith(byte[] data, byte[] prefix)
    {
        if (data.length < prefix.length)
        {
            return false;
        }
        for (int i = 0; i < prefix.length; i++)
        {
            if (data[i] != prefix[i])
            {
                return false;
            }
        }
        return true;
    }
}
