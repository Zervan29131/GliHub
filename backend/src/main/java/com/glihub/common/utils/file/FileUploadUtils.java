package com.glihub.common.utils.file;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Objects;
import org.apache.commons.io.FilenameUtils;
import org.springframework.web.multipart.MultipartFile;
import com.glihub.common.config.GliHubConfig;
import com.glihub.common.constant.Constants;
import com.glihub.common.exception.file.FileNameLengthLimitExceededException;
import com.glihub.common.exception.file.FileSizeLimitExceededException;
import com.glihub.common.exception.file.InvalidExtensionException;
import com.glihub.common.utils.DateUtils;
import com.glihub.common.utils.StringUtils;
import com.glihub.common.utils.uuid.Seq;

/**
 * 文件上传工具类
 *
 * @author glihub
 */
public class FileUploadUtils
{
    /**
     * 默认大小 20M（与 spring.servlet.multipart.max-file-size 对齐）
     */
    public static final long DEFAULT_MAX_SIZE = 20L * 1024 * 1024;

    /**
     * Excel 导入大小上限 10M
     */
    public static final long DEFAULT_MAX_OFFICE_SIZE = 10L * 1024 * 1024;

    /**
     * 默认的文件名最大长度 100
     */
    public static final int DEFAULT_FILE_NAME_LENGTH = 100;

    /**
     * 默认上传的地址
     */
    private static String defaultBaseDir = GliHubConfig.getProfile();

    public static void setDefaultBaseDir(String defaultBaseDir)
    {
        FileUploadUtils.defaultBaseDir = defaultBaseDir;
    }

    public static String getDefaultBaseDir()
    {
        return defaultBaseDir;
    }

    /**
     * 以默认配置进行文件上传
     *
     * @param file 上传的文件
     * @return 文件名称
     * @throws Exception
     */
    public static final String upload(MultipartFile file) throws IOException
    {
        try
        {
            return upload(getDefaultBaseDir(), file, MimeTypeUtils.DEFAULT_ALLOWED_EXTENSION);
        }
        catch (Exception e)
        {
            throw new IOException(e.getMessage(), e);
        }
    }

    /**
     * 根据文件路径上传
     *
     * @param baseDir 相对应用的基目录
     * @param file 上传的文件
     * @return 文件名称
     * @throws IOException
     */
    public static final String upload(String baseDir, MultipartFile file) throws IOException
    {
        try
        {
            return upload(baseDir, file, MimeTypeUtils.DEFAULT_ALLOWED_EXTENSION);
        }
        catch (Exception e)
        {
            throw new IOException(e.getMessage(), e);
        }
    }

    /**
     * 文件上传
     *
     * @param baseDir 相对应用的基目录
     * @param file 上传的文件
     * @param allowedExtension 上传文件类型
     * @return 返回上传成功的文件名
     * @throws FileSizeLimitExceededException 如果超出最大大小
     * @throws FileNameLengthLimitExceededException 文件名太长
     * @throws IOException 比如读写文件出错时
     * @throws InvalidExtensionException 文件校验异常
     */
    public static final String upload(String baseDir, MultipartFile file, String[] allowedExtension)
            throws FileSizeLimitExceededException, IOException, FileNameLengthLimitExceededException,
            InvalidExtensionException
    {
        if (file == null || file.isEmpty())
        {
            throw new IOException("上传文件不能为空");
        }
        String origName = Objects.requireNonNull(file.getOriginalFilename(), "文件名不能为空");
        if (origName.contains("..") || origName.contains("/") || origName.contains("\\") || origName.indexOf('\0') >= 0)
        {
            throw new IOException("非法文件名（检测到路径穿越或控制字符）: " + origName);
        }
        int fileNamelength = origName.length();
        if (fileNamelength > FileUploadUtils.DEFAULT_FILE_NAME_LENGTH)
        {
            throw new FileNameLengthLimitExceededException(FileUploadUtils.DEFAULT_FILE_NAME_LENGTH);
        }

        assertAllowed(file, allowedExtension);
        assertMagicHeaderMatchesExtension(file, getExtension(file));

        String fileName = extractFilename(file);

        Path basePath = Paths.get(baseDir).toAbsolutePath().normalize();
        File desc = getAbsoluteFile(baseDir, fileName);
        Path targetPath = desc.toPath().toAbsolutePath().normalize();
        if (!targetPath.startsWith(basePath))
        {
            throw new IOException("非法上传路径穿越: " + fileName);
        }
        file.transferTo(targetPath);
        return getPathFileName(baseDir, fileName);
    }

    /**
     * 编码文件名
     */
    public static final String extractFilename(MultipartFile file)
    {
        String rawBase = FilenameUtils.getBaseName(file.getOriginalFilename());
        String safeBase = (rawBase != null ? rawBase : "file").replaceAll("[^a-zA-Z0-9_\\-\\u4e00-\\u9fa5]", "_");
        if (safeBase.length() > 48)
        {
            safeBase = safeBase.substring(0, 48);
        }
        String safeExt = getExtension(file).replaceAll("[^a-zA-Z0-9]", "").toLowerCase();
        return StringUtils.format("{}/{}_{}.{}", DateUtils.datePath(),
                safeBase, Seq.getId(Seq.uploadSeqType), safeExt);
    }

    public static final File getAbsoluteFile(String uploadDir, String fileName) throws IOException
    {
        File desc = new File(uploadDir + File.separator + fileName);

        if (!desc.exists())
        {
            if (!desc.getParentFile().exists())
            {
                desc.getParentFile().mkdirs();
            }
        }
        return desc;
    }

    public static final String getPathFileName(String uploadDir, String fileName) throws IOException
    {
        int dirLastIndex = GliHubConfig.getProfile().length() + 1;
        String currentDir = StringUtils.substring(uploadDir, dirLastIndex);
        return Constants.RESOURCE_PREFIX + "/" + currentDir + "/" + fileName;
    }

    /**
     * 文件大小校验
     *
     * @param file 上传的文件
     * @return
     * @throws FileSizeLimitExceededException 如果超出最大大小
     * @throws InvalidExtensionException
     */
    public static final void assertAllowed(MultipartFile file, String[] allowedExtension)
            throws FileSizeLimitExceededException, InvalidExtensionException
    {
        long size = file.getSize();
        if (size > DEFAULT_MAX_SIZE)
        {
            throw new FileSizeLimitExceededException(DEFAULT_MAX_SIZE / 1024 / 1024);
        }

        String fileName = file.getOriginalFilename();
        String extension = getExtension(file);
        if (allowedExtension != null && !isAllowedExtension(extension, allowedExtension))
        {
            if (allowedExtension == MimeTypeUtils.IMAGE_EXTENSION)
            {
                throw new InvalidExtensionException.InvalidImageExtensionException(allowedExtension, extension,
                        fileName);
            }
            else if (allowedExtension == MimeTypeUtils.FLASH_EXTENSION)
            {
                throw new InvalidExtensionException.InvalidFlashExtensionException(allowedExtension, extension,
                        fileName);
            }
            else if (allowedExtension == MimeTypeUtils.MEDIA_EXTENSION)
            {
                throw new InvalidExtensionException.InvalidMediaExtensionException(allowedExtension, extension,
                        fileName);
            }
            else if (allowedExtension == MimeTypeUtils.VIDEO_EXTENSION)
            {
                throw new InvalidExtensionException.InvalidVideoExtensionException(allowedExtension, extension,
                        fileName);
            }
            else
            {
                throw new InvalidExtensionException(allowedExtension, extension, fileName);
            }
        }
    }

    /**
     * 校验文件魔数与扩展名一致性，防止伪装文件绕过扩展名白名单
     */
    public static final void assertMagicHeaderMatchesExtension(MultipartFile file, String extension) throws IOException
    {
        if (file == null || extension == null)
        {
            throw new IOException("文件或扩展名为空");
        }
        String ext = extension.toLowerCase();
        byte[] head = new byte[12];
        int read;
        try (InputStream is = file.getInputStream())
        {
            read = is.read(head);
        }
        if (read <= 0)
        {
            throw new IOException("不允许上传空文件");
        }
        switch (ext)
        {
            case "jpg", "jpeg" -> {
                if (read < 3 || (head[0] & 0xFF) != 0xFF || (head[1] & 0xFF) != 0xD8 || (head[2] & 0xFF) != 0xFF)
                {
                    throw new IOException("文件内容与 JPEG 扩展名不匹配");
                }
            }
            case "png" -> {
                if (read < 4 || (head[0] & 0xFF) != 0x89 || head[1] != 0x50 || head[2] != 0x4E || head[3] != 0x47)
                {
                    throw new IOException("文件内容与 PNG 扩展名不匹配");
                }
            }
            case "gif" -> {
                if (read < 4 || head[0] != 'G' || head[1] != 'I' || head[2] != 'F' || head[3] != '8')
                {
                    throw new IOException("文件内容与 GIF 扩展名不匹配");
                }
            }
            case "bmp" -> {
                if (read < 2 || head[0] != 'B' || head[1] != 'M')
                {
                    throw new IOException("文件内容与 BMP 扩展名不匹配");
                }
            }
            case "pdf" -> {
                if (read < 4 || head[0] != '%' || head[1] != 'P' || head[2] != 'D' || head[3] != 'F')
                {
                    throw new IOException("文件内容与 PDF 扩展名不匹配");
                }
            }
            case "xlsx", "docx", "pptx", "zip" -> {
                if (read < 4 || head[0] != 0x50 || head[1] != 0x4B || head[2] != 0x03 || head[3] != 0x04)
                {
                    throw new IOException("文件内容与 OOXML/ZIP 格式魔数不匹配");
                }
            }
            case "xls", "doc", "ppt" -> {
                if (read < 4 || (head[0] & 0xFF) != 0xD0 || (head[1] & 0xFF) != 0xCF || (head[2] & 0xFF) != 0x11 || (head[3] & 0xFF) != 0xE0)
                {
                    throw new IOException("文件内容与 OLE2 Office 格式魔数不匹配");
                }
            }
            default -> {
                // txt / csv / mp4 等允许通过基础文本或媒体流校验，但拒绝明显 HTML/SVG 脚本注入
                String sample = new String(head, 0, Math.min(read, 12)).trim().toLowerCase();
                if (("txt".equals(ext) || "csv".equals(ext)) && (sample.startsWith("<script") || sample.startsWith("<svg") || sample.startsWith("<!doc")))
                {
                    throw new IOException("拒绝在文本/CSV 中嵌入可执行 HTML/SVG 标签");
                }
            }
        }
    }

    /**
     * 判断MIME类型是否是允许的MIME类型
     *
     * @param extension
     * @param allowedExtension
     * @return
     */
    public static final boolean isAllowedExtension(String extension, String[] allowedExtension)
    {
        for (String str : allowedExtension)
        {
            if (str.equalsIgnoreCase(extension))
            {
                return true;
            }
        }
        return false;
    }

    /**
     * 获取文件名的后缀
     *
     * @param file 表单文件
     * @return 后缀名
     */
    public static final String getExtension(MultipartFile file)
    {
        String extension = FilenameUtils.getExtension(file.getOriginalFilename());
        if (StringUtils.isEmpty(extension))
        {
            extension = MimeTypeUtils.getExtension(Objects.requireNonNull(file.getContentType()));
        }
        return extension;
    }
}
