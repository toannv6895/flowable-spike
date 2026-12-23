-- DOC-09: template model + Generate Document. One row per deployed
-- template version; variations_json mirrors the observed Enterprise
-- shape {templateType, variationContentType, templateVariations:[...]}
-- with each variation's bytes in the shared file storage under
-- templateFileResourceId. Deleted is soft so a removed seed template is
-- not re-seeded.
create table template_definition (
    id varchar(255) not null primary key,
    tenant_id varchar(255) not null,
    template_key varchar(255) not null,
    name varchar(255) not null,
    version integer not null,
    template_type varchar(64) not null,
    variation_content_type varchar(64) not null,
    variations_json text not null,
    deleted boolean not null default false,
    created_at timestamp(6) with time zone not null,
    updated_at timestamp(6) with time zone not null,
    constraint uq_template_definition_version
        unique (tenant_id, template_key, version)
);
