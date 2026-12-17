package com.example.spike.identity.admin;
import java.time.Instant;
import jakarta.persistence.*;
@Entity
@Table(name="identity_provider_config", uniqueConstraints=@UniqueConstraint(columnNames={"tenant_id"}))
public class IdentityProviderConfigEntity {
 @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
 @Column(name="tenant_id",nullable=false) private String tenantId;
 @Column(name="draft_json",length=100000) private String draftJson;
 @Column(name="active_json",length=100000) private String activeJson;
 @Column(name="previous_active_json",length=100000) private String previousActiveJson;
 @Column(nullable=false) private String status="DRAFT";
 @Column(nullable=false) private long version;
 @Column(name="updated_by") private String updatedBy;
 @Column(name="updated_at",nullable=false) private Instant updatedAt=Instant.now();
 @Column(name="last_test_json",length=100000) private String lastTestJson;
 public Long getId(){return id;} public String getTenantId(){return tenantId;} public void setTenantId(String v){tenantId=v;}
 public String getDraftJson(){return draftJson;} public void setDraftJson(String v){draftJson=v;}
 public String getActiveJson(){return activeJson;} public void setActiveJson(String v){activeJson=v;}
 public String getPreviousActiveJson(){return previousActiveJson;} public void setPreviousActiveJson(String v){previousActiveJson=v;}
 public String getStatus(){return status;} public void setStatus(String v){status=v;}
 public long getVersion(){return version;} public void setVersion(long v){version=v;}
 public String getUpdatedBy(){return updatedBy;} public void setUpdatedBy(String v){updatedBy=v;}
 public Instant getUpdatedAt(){return updatedAt;} public void touch(){updatedAt=Instant.now();}
 public String getLastTestJson(){return lastTestJson;} public void setLastTestJson(String v){lastTestJson=v;}
}
