-- DOC-06 form attachment depth: a content item referenced by a
-- successful form submission is no longer "new" for the attachment
-- allowDelete=newOnly policy.
ALTER TABLE content_item ADD COLUMN submitted_at timestamp(6) with time zone;
ALTER TABLE content_item ADD COLUMN submitted_by VARCHAR(255);
