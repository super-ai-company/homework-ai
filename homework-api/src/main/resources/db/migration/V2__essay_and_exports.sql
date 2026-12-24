ALTER TABLE hw_page ADD COLUMN review JSON NULL COMMENT '作文点评：praise/improve/before/after';
ALTER TABLE hw_item ADD COLUMN kind VARCHAR(8) NOT NULL DEFAULT '' COMMENT 'essay = 作文里的错字病句';
