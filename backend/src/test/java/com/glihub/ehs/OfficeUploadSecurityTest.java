package com.glihub.ehs;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import com.glihub.common.annotation.Excel;
import com.glihub.common.exception.UtilException;
import com.glihub.common.utils.file.FileUploadUtils;
import com.glihub.common.utils.file.FileUtils;
import com.glihub.common.utils.file.MimeTypeUtils;
import com.glihub.common.utils.poi.ExcelUtil;
import com.glihub.common.utils.poi.OfficeFileSecurityValidator;
import com.glihub.web.controller.common.CommonController;

/**
 * P0-01 Apache POI 5.4.1 Office 解析安全、ZIP Bomb / CVE-2025-31672 防护与路径穿越回归测试。
 */
public class OfficeUploadSecurityTest
{
    public static class SampleUserRow
    {
        @Excel(name = "用户名")
        private String userName;
        @Excel(name = "工号")
        private Long code;

        public SampleUserRow() {}
        public SampleUserRow(String userName, Long code) { this.userName = userName; this.code = code; }

        public String getUserName() { return userName; }
        public void setUserName(String userName) { this.userName = userName; }
        public Long getCode() { return code; }
        public void setCode(Long code) { this.code = code; }
    }

    @Test
    public void testPoi541ExportAndImportRoundTrip() throws Exception
    {
        ExcelUtil<SampleUserRow> exportUtil = new ExcelUtil<>(SampleUserRow.class);
        exportUtil.init(List.of(new SampleUserRow("alice", 1001L), new SampleUserRow("bob", 1002L)),
                "users", "", Excel.Type.EXPORT);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (XSSFWorkbook wb = new XSSFWorkbook())
        {
            var sh = wb.createSheet("users");
            var r0 = sh.createRow(0);
            r0.createCell(0).setCellValue("用户名");
            r0.createCell(1).setCellValue("工号");
            var r1 = sh.createRow(1);
            r1.createCell(0).setCellValue("alice");
            r1.createCell(1).setCellValue(1001);
            var r2 = sh.createRow(2);
            r2.createCell(0).setCellValue("bob");
            r2.createCell(1).setCellValue(1002);
            wb.write(bos);
        }

        byte[] xlsxBytes = OfficeFileSecurityValidator.validateAndReadOfficeStream(
                new ByteArrayInputStream(bos.toByteArray()), 10L * 1024 * 1024);
        assertTrue(xlsxBytes.length > 100);

        ExcelUtil<SampleUserRow> importUtil = new ExcelUtil<>(SampleUserRow.class);
        List<SampleUserRow> parsed = importUtil.importExcel(new ByteArrayInputStream(xlsxBytes));
        assertEquals(2, parsed.size());
        assertEquals("alice", parsed.get(0).getUserName());
        assertEquals(1001L, parsed.get(0).getCode());
        assertEquals("bob", parsed.get(1).getUserName());

        // Verify exportExcel streaming path disposes cleanly without throwing
        MockHttpServletResponse resp = new MockHttpServletResponse();
        exportUtil.exportExcel(resp, List.of(new SampleUserRow("carol", 1003L)), "users");
        assertTrue(resp.getContentAsByteArray().length > 100);
    }

    @Test
    public void testRejectDuplicateZipEntriesCve202531672() throws Exception
    {
        // Use ZipOutputStream-like raw ZIP craft via two entries (Java ZipOutputStream rejects duplicate names directly,
        // so construct via raw headers by concatenating two valid ZIP local entries with central dir or testing validator helper)
        byte[] crafted = buildZipWithDuplicateEntryName();
        UtilException ex = assertThrows(UtilException.class, () ->
                OfficeFileSecurityValidator.validateAndReadOfficeStream(new ByteArrayInputStream(crafted), 10L * 1024 * 1024));
        assertTrue(ex.getMessage().contains("重复 ZIP 条目") || ex.getMessage().contains("CVE-2025-31672"));
    }

    @Test
    public void testRejectZipBombHighInflateRatio() throws Exception
    {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(bos))
        {
            zos.setLevel(Deflater.BEST_COMPRESSION);
            zos.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml"));
            // 2 MB of zeros compresses down to ~2 KB (> 1000:1 inflate ratio, triggers minInflateRatio=0.01)
            byte[] zeros = new byte[2 * 1024 * 1024];
            zos.write(zeros);
            zos.closeEntry();
        }
        assertThrows(UtilException.class, () ->
                OfficeFileSecurityValidator.validateAndReadOfficeStream(new ByteArrayInputStream(bos.toByteArray()), 10L * 1024 * 1024));
    }

    @Test
    public void testRejectPathTraversalAndFakeHtmlOfficeUpload() throws Exception
    {
        // Path traversal entry inside OOXML ZIP
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(bos))
        {
            zos.putNextEntry(new ZipEntry("../../etc/passwd"));
            zos.write("root:x:0:0".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        assertThrows(UtilException.class, () ->
                OfficeFileSecurityValidator.validateAndReadOfficeStream(new ByteArrayInputStream(bos.toByteArray()), 10L * 1024 * 1024));

        // Disguised HTML content claimed as .xlsx
        MockMultipartFile fakeXlsx = new MockMultipartFile(
                "file", "report.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8));
        assertThrows(Exception.class, () ->
                FileUploadUtils.assertMagicHeaderMatchesExtension(fakeXlsx, "xlsx"));

        // Path traversal filename & download checks
        assertFalse(FileUtils.checkAllowDownload("../../etc/passwd"));
        assertFalse(FileUtils.checkAllowDownload("/etc/passwd"));
        assertFalse(java.util.Arrays.asList(MimeTypeUtils.DEFAULT_ALLOWED_EXTENSION).contains("html"));

        CommonController cc = new CommonController(null);
        MockHttpServletResponse resp = new MockHttpServletResponse();
        cc.fileDownload("../../secret.txt", false, resp, new MockHttpServletRequest());
        assertEquals(400, resp.getStatus());
    }

    private static byte[] buildZipWithDuplicateEntryName() throws Exception
    {
        ByteArrayOutputStream part1 = new ByteArrayOutputStream();
        try (ZipOutputStream z1 = new ZipOutputStream(part1))
        {
            z1.putNextEntry(new ZipEntry("[Content_Types].xml"));
            z1.write("<Types/>".getBytes(StandardCharsets.UTF_8));
            z1.closeEntry();
            // Craft duplicate normalized entry via backslash variant normalized in validator
            z1.putNextEntry(new ZipEntry("xl/workbook.xml"));
            z1.write("<workbook/>".getBytes(StandardCharsets.UTF_8));
            z1.closeEntry();
            z1.putNextEntry(new ZipEntry("xl\\workbook.xml"));
            z1.write("<workbook/>".getBytes(StandardCharsets.UTF_8));
            z1.closeEntry();
        }
        return part1.toByteArray();
    }
}
