package com.glihub.ehs.domain;

import com.glihub.common.core.domain.BaseEntity;

/**
 * EHS 安全知识库源文档实体 ehs_kb_document
 */
public class EhsKbDocument extends BaseEntity
{
    private static final long serialVersionUID = 1L;

    private Long docId;
    private Integer noticeId;
    private String docTitle;
    private String docCategory;
    private String standardCode;
    private String filePath;
    private String ocrEngine;
    private Integer chunkCount;
    private String parseStatus;
    private String tenantId;
    private String sourceAuthority;
    private String applicableRegion;
    private String applicableIndustry;
    private java.sql.Date effectiveDate;
    private java.sql.Date repealDate;
    private String docVersion;
    private String validityStatus;

    public Long getDocId() { return docId; }
    public void setDocId(Long docId) { this.docId = docId; }

    public Integer getNoticeId() { return noticeId; }
    public void setNoticeId(Integer noticeId) { this.noticeId = noticeId; }

    public String getDocTitle() { return docTitle; }
    public void setDocTitle(String docTitle) { this.docTitle = docTitle; }

    public String getDocCategory() { return docCategory; }
    public void setDocCategory(String docCategory) { this.docCategory = docCategory; }

    public String getStandardCode() { return standardCode; }
    public void setStandardCode(String standardCode) { this.standardCode = standardCode; }

    public String getFilePath() { return filePath; }
    public void setFilePath(String filePath) { this.filePath = filePath; }

    public String getOcrEngine() { return ocrEngine; }
    public void setOcrEngine(String ocrEngine) { this.ocrEngine = ocrEngine; }

    public Integer getChunkCount() { return chunkCount; }
    public void setChunkCount(Integer chunkCount) { this.chunkCount = chunkCount; }

    public String getParseStatus() { return parseStatus; }
    public void setParseStatus(String parseStatus) { this.parseStatus = parseStatus; }

    public String getTenantId() { return tenantId; }
    public void setTenantId(String tenantId) { this.tenantId = tenantId; }

    public String getSourceAuthority() { return sourceAuthority; }
    public void setSourceAuthority(String sourceAuthority) { this.sourceAuthority = sourceAuthority; }

    public String getApplicableRegion() { return applicableRegion; }
    public void setApplicableRegion(String applicableRegion) { this.applicableRegion = applicableRegion; }

    public String getApplicableIndustry() { return applicableIndustry; }
    public void setApplicableIndustry(String applicableIndustry) { this.applicableIndustry = applicableIndustry; }

    public java.sql.Date getEffectiveDate() { return effectiveDate; }
    public void setEffectiveDate(java.sql.Date effectiveDate) { this.effectiveDate = effectiveDate; }

    public java.sql.Date getRepealDate() { return repealDate; }
    public void setRepealDate(java.sql.Date repealDate) { this.repealDate = repealDate; }

    public String getDocVersion() { return docVersion; }
    public void setDocVersion(String docVersion) { this.docVersion = docVersion; }

    public String getValidityStatus() { return validityStatus; }
    public void setValidityStatus(String validityStatus) { this.validityStatus = validityStatus; }
}
