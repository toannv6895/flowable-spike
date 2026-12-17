package com.example.spike.identity.admin;
import java.time.Instant;
import jakarta.persistence.*;
@Entity @Table(name="identity_admin_audit", indexes=@Index(name="idx_identity_audit_tenant",columnList="tenant_id,created_at"))
public class IdentityAdminAuditEntity{
 @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
 @Column(name="tenant_id",nullable=false) private String tenantId;
 @Column(nullable=false) private String action;
 @Column(nullable=false) private String actor;
 @Column(length=4000) private String detail;
 @Column(name="created_at",nullable=false) private Instant createdAt=Instant.now();
 public Long getId(){return id;} public String getTenantId(){return tenantId;} public void setTenantId(String v){tenantId=v;}
 public String getAction(){return action;} public void setAction(String v){action=v;}
 public String getActor(){return actor;} public void setActor(String v){actor=v;}
 public String getDetail(){return detail;} public void setDetail(String v){detail=v;}
 public Instant getCreatedAt(){return createdAt;}
}
