CREATE TABLE hw_user (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  open_id VARCHAR(120) NOT NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  last_seen_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_user_openid (open_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='小程序用户，不存手机号和头像';

CREATE TABLE hw_session (
  token_hash CHAR(64) PRIMARY KEY,
  user_id BIGINT NOT NULL,
  expires_at DATETIME NOT NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_session_user (user_id),
  CONSTRAINT fk_session_user FOREIGN KEY (user_id) REFERENCES hw_user(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='登录态，只存摘要';

CREATE TABLE hw_child (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  name VARCHAR(20) NOT NULL,
  grade TINYINT NOT NULL COMMENT '1-9 年级',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_child_user (user_id),
  CONSTRAINT fk_child_user FOREIGN KEY (user_id) REFERENCES hw_user(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE hw_homework (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  child_id BIGINT NOT NULL,
  grade TINYINT NOT NULL,
  title VARCHAR(80) NOT NULL DEFAULT '',
  submitted TINYINT(1) NOT NULL DEFAULT 0,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_hw_child (child_id, id),
  KEY idx_hw_user (user_id, id),
  CONSTRAINT fk_hw_user FOREIGN KEY (user_id) REFERENCES hw_user(id) ON DELETE CASCADE,
  CONSTRAINT fk_hw_child FOREIGN KEY (child_id) REFERENCES hw_child(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='一次作业，1-6 页';

CREATE TABLE hw_page (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  homework_id BIGINT NOT NULL,
  user_id BIGINT NOT NULL,
  page_no TINYINT NOT NULL,
  subject VARCHAR(16) NOT NULL DEFAULT '' COMMENT '一次可能混拍几科，按页记',
  image_key VARCHAR(80) NOT NULL,
  width INT NOT NULL,
  height INT NOT NULL,
  status VARCHAR(12) NOT NULL DEFAULT 'uploaded' COMMENT 'uploaded/pending/grading/explaining/done/failed',
  explained TINYINT(1) NOT NULL DEFAULT 0 COMMENT '讲解是否已生成',
  attempts TINYINT NOT NULL DEFAULT 0,
  error_code VARCHAR(40) NOT NULL DEFAULT '',
  claimed_at DATETIME(3) NULL,
  graded_at DATETIME NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_page (homework_id, page_no),
  KEY idx_page_status (status, id),
  KEY idx_page_user_day (user_id, created_at),
  CONSTRAINT fk_page_hw FOREIGN KEY (homework_id) REFERENCES hw_homework(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='作业页，也是批改任务队列';

CREATE TABLE hw_item (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  page_id BIGINT NOT NULL,
  homework_id BIGINT NOT NULL,
  user_id BIGINT NOT NULL,
  seq SMALLINT NOT NULL,
  no VARCHAR(40) NOT NULL DEFAULT '',
  stem VARCHAR(1000) NOT NULL DEFAULT '',
  student VARCHAR(1000) NOT NULL DEFAULT '',
  answer VARCHAR(1000) NOT NULL DEFAULT '',
  verdict VARCHAR(8) NOT NULL COMMENT 'correct/wrong/blank/unsure，当前结论',
  ai_verdict VARCHAR(8) NOT NULL COMMENT '机器结论，家长改判后保留',
  x0 SMALLINT NOT NULL, y0 SMALLINT NOT NULL, x1 SMALLINT NOT NULL, y1 SMALLINT NOT NULL COMMENT '千分比坐标',
  note VARCHAR(500) NOT NULL DEFAULT '',
  knowledge VARCHAR(60) NOT NULL DEFAULT '',
  error_type VARCHAR(20) NOT NULL DEFAULT '',
  cause VARCHAR(1000) NOT NULL DEFAULT '',
  hint VARCHAR(1000) NOT NULL DEFAULT '',
  steps JSON NULL,
  user_fixed TINYINT(1) NOT NULL DEFAULT 0,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_item (page_id, seq),
  KEY idx_item_hw (homework_id, verdict),
  CONSTRAINT fk_item_page FOREIGN KEY (page_id) REFERENCES hw_page(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='一个作答点';

CREATE TABLE hw_mistake (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  child_id BIGINT NOT NULL,
  item_id BIGINT NOT NULL,
  subject VARCHAR(16) NOT NULL DEFAULT '',
  knowledge VARCHAR(60) NOT NULL DEFAULT '',
  mastered TINYINT(1) NOT NULL DEFAULT 0,
  mastered_at DATETIME NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  UNIQUE KEY uk_mistake_item (item_id),
  KEY idx_mistake_child (child_id, mastered, id),
  CONSTRAINT fk_mistake_item FOREIGN KEY (item_id) REFERENCES hw_item(id) ON DELETE CASCADE,
  CONSTRAINT fk_mistake_child FOREIGN KEY (child_id) REFERENCES hw_child(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE hw_practice (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  item_id BIGINT NOT NULL,
  user_id BIGINT NOT NULL,
  stem VARCHAR(1000) NOT NULL,
  answer VARCHAR(1000) NOT NULL,
  steps JSON NULL,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_practice_item (item_id, id),
  KEY idx_practice_user_day (user_id, created_at),
  CONSTRAINT fk_practice_item FOREIGN KEY (item_id) REFERENCES hw_item(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE hw_feedback (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  user_id BIGINT NOT NULL,
  item_id BIGINT NULL,
  kind VARCHAR(16) NOT NULL COMMENT 'verdict 改判 / suggest 建议',
  ai_verdict VARCHAR(8) NOT NULL DEFAULT '',
  user_verdict VARCHAR(8) NOT NULL DEFAULT '',
  content VARCHAR(500) NOT NULL DEFAULT '',
  handled TINYINT(1) NOT NULL DEFAULT 0,
  reply VARCHAR(500) NOT NULL DEFAULT '',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_feedback_state (handled, id),
  CONSTRAINT fk_feedback_user FOREIGN KEY (user_id) REFERENCES hw_user(id) ON DELETE CASCADE,
  CONSTRAINT fk_feedback_item FOREIGN KEY (item_id) REFERENCES hw_item(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE hw_ai_call (
  id BIGINT PRIMARY KEY AUTO_INCREMENT,
  purpose VARCHAR(16) NOT NULL,
  model VARCHAR(80) NOT NULL,
  prompt_version VARCHAR(20) NOT NULL,
  page_id BIGINT NULL,
  ok TINYINT(1) NOT NULL,
  error_type VARCHAR(40) NOT NULL DEFAULT '',
  ms INT NOT NULL,
  prompt_tokens INT NOT NULL DEFAULT 0,
  completion_tokens INT NOT NULL DEFAULT 0,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  KEY idx_ai_time (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='只记耗时用量，不记作业内容';

CREATE TABLE hw_usage (
  user_id BIGINT NOT NULL,
  day DATE NOT NULL,
  pages INT NOT NULL DEFAULT 0,
  extras INT NOT NULL DEFAULT 0 COMMENT '练习题和补讲解次数',
  PRIMARY KEY (user_id, day),
  CONSTRAINT fk_usage_user FOREIGN KEY (user_id) REFERENCES hw_user(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='每日用量，删作业不退额度';
