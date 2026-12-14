package com.glihub.web.controller.common;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import com.glihub.common.config.GliHubConfig;
import com.glihub.common.constant.Constants;
import com.glihub.common.core.domain.AjaxResult;
import com.glihub.common.utils.StringUtils;
import com.glihub.common.utils.file.FileUploadUtils;
import com.glihub.common.utils.file.FileUtils;
import com.glihub.framework.config.ServerConfig;

/**
 * 通用请求处理
 * 
 * @author glihub
 */
@RestController
@RequestMapping("/common")
public class CommonController
{
    private static final Logger log = LoggerFactory.getLogger(CommonController.class);

    private final ServerConfig serverConfig;

    public CommonController(ServerConfig serverConfig)
    {
        this.serverConfig = serverConfig;
    }

    private static final String FILE_DELIMETER = ",";

    /**
     * 通用下载请求
     * 
     * @param fileName 文件名称
     * @param delete 是否删除
     */
    @GetMapping("/download")
    public void fileDownload(String fileName, Boolean delete, HttpServletResponse response, HttpServletRequest request)
    {
        try
        {
            if (!FileUtils.checkAllowDownload(fileName))
            {
                response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
                return;
            }
            Path baseDir = Paths.get(GliHubConfig.getDownloadPath()).toAbsolutePath().normalize();
            Path targetPath = baseDir.resolve(fileName).normalize();
            if (!targetPath.startsWith(baseDir) || !Files.isRegularFile(targetPath))
            {
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                return;
            }
            String realFileName = System.currentTimeMillis() + targetPath.getFileName().toString().substring(targetPath.getFileName().toString().indexOf("_") + 1);

            response.setContentType(MediaType.APPLICATION_OCTET_STREAM_VALUE);
            FileUtils.setAttachmentResponseHeader(response, realFileName);
            FileUtils.writeBytes(targetPath.toString(), response.getOutputStream());
            if (Boolean.TRUE.equals(delete))
            {
                FileUtils.deleteFile(targetPath.toString());
            }
        }
        catch (Exception e)
        {
            log.error("下载文件失败", e);
        }
    }

    /**
     * 通用上传请求（单个）
     */
    @PostMapping("/upload")
    public AjaxResult uploadFile(MultipartFile file) throws Exception
    {
        try
        {
            // 上传文件路径
            String filePath = GliHubConfig.getUploadPath();
            // 上传并返回新文件名称
            String fileName = FileUploadUtils.upload(filePath, file);
            String url = serverConfig.getUrl() + fileName;
            AjaxResult ajax = AjaxResult.success();
            ajax.put("url", url);
            ajax.put("fileName", fileName);
            ajax.put("newFileName", FileUtils.getName(fileName));
            ajax.put("originalFilename", file.getOriginalFilename());
            return ajax;
        }
        catch (Exception e)
        {
            return AjaxResult.error(e.getMessage());
        }
    }

    /**
     * 通用上传请求（多个）
     */
    @PostMapping("/uploads")
    public AjaxResult uploadFiles(List<MultipartFile> files) throws Exception
    {
        try
        {
            // 上传文件路径
            String filePath = GliHubConfig.getUploadPath();
            List<String> urls = new ArrayList<String>();
            List<String> fileNames = new ArrayList<String>();
            List<String> newFileNames = new ArrayList<String>();
            List<String> originalFilenames = new ArrayList<String>();
            for (MultipartFile file : files)
            {
                // 上传并返回新文件名称
                String fileName = FileUploadUtils.upload(filePath, file);
                String url = serverConfig.getUrl() + fileName;
                urls.add(url);
                fileNames.add(fileName);
                newFileNames.add(FileUtils.getName(fileName));
                originalFilenames.add(file.getOriginalFilename());
            }
            AjaxResult ajax = AjaxResult.success();
            ajax.put("urls", StringUtils.join(urls, FILE_DELIMETER));
            ajax.put("fileNames", StringUtils.join(fileNames, FILE_DELIMETER));
            ajax.put("newFileNames", StringUtils.join(newFileNames, FILE_DELIMETER));
            ajax.put("originalFilenames", StringUtils.join(originalFilenames, FILE_DELIMETER));
            return ajax;
        }
        catch (Exception e)
        {
            return AjaxResult.error(e.getMessage());
        }
    }

    /**
     * 本地资源通用下载
     */
    @GetMapping("/download/resource")
    public void resourceDownload(String resource, HttpServletRequest request, HttpServletResponse response)
            throws Exception
    {
        try
        {
            if (!FileUtils.checkAllowDownload(resource))
            {
                response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
                return;
            }
            // 本地资源路径
            Path baseProfile = Paths.get(GliHubConfig.getProfile()).toAbsolutePath().normalize();
            String subPath = StringUtils.substringAfter(resource, Constants.RESOURCE_PREFIX);
            while (subPath.startsWith("/"))
            {
                subPath = subPath.substring(1);
            }
            Path downloadPath = baseProfile.resolve(subPath).normalize();
            if (!downloadPath.startsWith(baseProfile) || !Files.isRegularFile(downloadPath))
            {
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                return;
            }
            // 下载名称
            String downloadName = downloadPath.getFileName().toString();
            response.setContentType(MediaType.APPLICATION_OCTET_STREAM_VALUE);
            FileUtils.setAttachmentResponseHeader(response, downloadName);
            FileUtils.writeBytes(downloadPath.toString(), response.getOutputStream());
        }
        catch (Exception e)
        {
            log.error("下载文件失败", e);
        }
    }
}
