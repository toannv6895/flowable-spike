package com.example.spike.governance.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** Discussion comment on a deployment approval request. */
@Entity
@Table(name = "gov_approval_comment")
public class GovApprovalCommentEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name="tenant_id")
    private String tenantId;
    @Column(name="approval_id")
    private Long approvalId;
    @Column(name="author")
    private String author;
    @Column(name="body", length=4000)
    private String body;
    @Column(name="created_at")
    private Instant createdAt;
    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { this.tenantId=v; }
    public Long getApprovalId() { return approvalId; }
    public void setApprovalId(Long v) { this.approvalId=v; }
    public String getAuthor() { return author; }
    public void setAuthor(String v) { this.author=v; }
    public String getBody() { return body; }
    public void setBody(String v) { this.body=v; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant v) { this.createdAt=v; }
}
