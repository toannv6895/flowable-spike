package com.example.spike.identity.access;

import java.time.Instant;
import jakarta.persistence.*;
/** Batch4 identity/access persistence: SamlImportedConfig. */
@Entity @Table(name="identity_saml_imported_config")
public class SamlImportedConfig {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) private Long id;
    @Column(name="tenant_id", nullable=false)
    private String tenantId;
    @Column(name="preset")
    private String preset;
    @Column(name="entity_id")
    private String entityId;
    @Column(name="sso_url")
    private String ssoUrl;
    @Column(name="slo_url")
    private String sloUrl;
    @Column(name="name_id_formats")
    private String nameIdFormats;
    @Column(name="certificates_pem", length=20000)
    private String certificatesPem;
    @Column(name="cert_fingerprints")
    private String certFingerprints;
    @Column(name="valid_until")
    private Instant validUntil;
    @Column(name="created_at", nullable=false) private Instant createdAt=Instant.now();
    @Column(name="updated_at", nullable=false) private Instant updatedAt=Instant.now();
    public Long getId() { return id; }
    public String getTenantId() { return tenantId; }
    public void setTenantId(String v) { tenantId=v; }
    public String getPreset() { return preset; }
    public void setPreset(String v) { preset=v; }
    public String getEntityId() { return entityId; }
    public void setEntityId(String v) { entityId=v; }
    public String getSsoUrl() { return ssoUrl; }
    public void setSsoUrl(String v) { ssoUrl=v; }
    public String getSloUrl() { return sloUrl; }
    public void setSloUrl(String v) { sloUrl=v; }
    public String getNameIdFormats() { return nameIdFormats; }
    public void setNameIdFormats(String v) { nameIdFormats=v; }
    public String getCertificatesPem() { return certificatesPem; }
    public void setCertificatesPem(String v) { certificatesPem=v; }
    public String getCertFingerprints() { return certFingerprints; }
    public void setCertFingerprints(String v) { certFingerprints=v; }
    public Instant getValidUntil() { return validUntil; }
    public void setValidUntil(Instant v) { validUntil=v; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void touch() { updatedAt=Instant.now(); }
}
