ALTER TABLE hw_page
  ADD COLUMN recheck TINYINT NOT NULL DEFAULT 0 COMMENT '再细看一遍：0 不用，1 排队，2 正在看，3 看完，4 没看成',
  ADD COLUMN recheck_at DATETIME(3) NULL COMMENT '什么时候可以看，或什么时候开始看的',
  ADD COLUMN looks TINYINT NOT NULL DEFAULT 0 COMMENT '细看试了几次，和第一遍的 attempts 分开记',
  ADD COLUMN found SMALLINT NOT NULL DEFAULT 0 COMMENT '细看后补上或改了几处',
  ADD KEY idx_page_recheck (recheck, recheck_at);
