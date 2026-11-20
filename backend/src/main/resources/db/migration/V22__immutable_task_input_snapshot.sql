ALTER TABLE diagnosis_task
    ADD COLUMN input_digest varchar(64),
    ADD COLUMN input_snapshot text;
