ALTER TABLE hw_item
  ADD COLUMN ai_student VARCHAR(1000) NULL COMMENT '家长改过「孩子写的」时，留着机器原来读到的',
  ADD COLUMN ai_answer VARCHAR(1000) NULL COMMENT '家长改过「正确答案」时，留着机器原来给的',
  MODIFY verdict VARCHAR(8) NOT NULL COMMENT 'correct/wrong/blank/unsure，当前结论；skip 家长去掉的记号',
  MODIFY ai_verdict VARCHAR(8) NOT NULL COMMENT '机器结论，家长改判后保留；none 机器没批到、家长补的';
