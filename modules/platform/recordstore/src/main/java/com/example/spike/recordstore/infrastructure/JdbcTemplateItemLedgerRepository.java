package com.example.spike.recordstore.infrastructure;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import com.example.spike.recordstore.application.TemplateItemLedgerRepository;

/**
 * Sổ hạng mục template trên PostgreSQL (V68). Chỉ hoạt động khi kho
 * record chạy trên PostgreSQL như lịch sử cài template.
 */
@Repository
@Profile("postgres")
public class JdbcTemplateItemLedgerRepository
        implements TemplateItemLedgerRepository {

    private final JdbcTemplate jdbc;

    public JdbcTemplateItemLedgerRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<ItemRecord> find(String tenantId,
                                     String templateKey,
                                     String cloneSuffix, String kind,
                                     String itemKey) {
        List<ItemRecord> rows = jdbc.query("""
                select tenant_id, template_key, clone_suffix, kind,
                       item_key, package_version, content_hash,
                       content_json::text, previous_hash,
                       previous_json::text, previous_version, updated_at
                from record_template_item
                where tenant_id = ? and template_key = ?
                  and clone_suffix = ? and kind = ? and item_key = ?
                """, (rs, i) -> map(rs), tenantId, templateKey,
                cloneSuffix == null ? "" : cloneSuffix, kind, itemKey);
        return rows.stream().findFirst();
    }

    @Override
    public List<ItemRecord> list(String tenantId, String templateKey,
                                 String cloneSuffix) {
        return jdbc.query("""
                select tenant_id, template_key, clone_suffix, kind,
                       item_key, package_version, content_hash,
                       content_json::text, previous_hash,
                       previous_json::text, previous_version, updated_at
                from record_template_item
                where tenant_id = ? and template_key = ?
                  and clone_suffix = ?
                order by kind, item_key
                """, (rs, i) -> map(rs), tenantId, templateKey,
                cloneSuffix == null ? "" : cloneSuffix);
    }

    @Override
    public void record(String tenantId, String templateKey,
                       String cloneSuffix, String kind, String itemKey,
                       int packageVersion, String contentHash,
                       String contentJson, Instant now) {
        String suffix = cloneSuffix == null ? "" : cloneSuffix;
        // Một câu upsert atomic: nội dung cũ thành revision trước
        // chỉ khi hash thật sự đổi; cài lại đúng nội dung giữ nguyên
        // previous (rollback không bị ghi đè bởi lần cài no-op).
        // Không còn find-rồi-ghi đua nhau mất previous_*.
        jdbc.update("""
                insert into record_template_item
                    (id, tenant_id, template_key, clone_suffix,
                     kind, item_key, package_version, content_hash,
                     content_json, created_at, updated_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?)
                on conflict (tenant_id, template_key, clone_suffix,
                             kind, item_key)
                do update set
                    package_version = excluded.package_version,
                    previous_hash = case
                        when record_template_item.content_hash
                                <> excluded.content_hash
                        then record_template_item.content_hash
                        else record_template_item.previous_hash end,
                    previous_json = case
                        when record_template_item.content_hash
                                <> excluded.content_hash
                        then record_template_item.content_json
                        else record_template_item.previous_json end,
                    previous_version = case
                        when record_template_item.content_hash
                                <> excluded.content_hash
                        then record_template_item.package_version
                        else record_template_item.previous_version end,
                    content_hash = excluded.content_hash,
                    content_json = excluded.content_json,
                    updated_at = excluded.updated_at
                """, UUID.randomUUID(), tenantId, templateKey,
                suffix, kind, itemKey, packageVersion, contentHash,
                contentJson, Timestamp.from(now),
                Timestamp.from(now));
    }

    private static ItemRecord map(java.sql.ResultSet rs)
            throws java.sql.SQLException {
        Timestamp updated = rs.getTimestamp("updated_at");
        int previousVersion = rs.getInt("previous_version");
        return new ItemRecord(rs.getString("tenant_id"),
                rs.getString("template_key"),
                rs.getString("clone_suffix"), rs.getString("kind"),
                rs.getString("item_key"), rs.getInt("package_version"),
                rs.getString("content_hash"),
                rs.getString("content_json"),
                rs.getString("previous_hash"),
                rs.getString("previous_json"),
                rs.wasNull() ? null : previousVersion,
                updated == null ? Instant.EPOCH : updated.toInstant());
    }
}
