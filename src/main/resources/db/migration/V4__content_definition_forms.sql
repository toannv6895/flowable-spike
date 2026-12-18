-- DOC-04: document/content model authoring. A definition carries the
-- observed forms:{create,edit} metadata-form keys; deleted is a soft
-- delete so a removed default definition is not re-seeded and old
-- versions stay resolvable for items that still reference them.
alter table content_definition add column create_form_key varchar(255);
alter table content_definition add column edit_form_key varchar(255);
alter table content_definition add column deleted boolean not null default false;
