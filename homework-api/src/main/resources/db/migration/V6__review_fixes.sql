-- 要删的照片：先和作业记录一起记下，再删文件；没删成的定时重删
CREATE TABLE hw_trash (
  image_key VARCHAR(80) PRIMARY KEY,
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='等着删的照片，删掉就清';
ALTER TABLE hw_page ADD KEY idx_page_image (image_key);

-- 注销当天的用量留一份，当天重新登录接着算；只有不可逆的摘要，第二天清掉
CREATE TABLE hw_usage_left (
  who CHAR(64) NOT NULL COMMENT '登录标识的密钥摘要，还原不出是谁',
  day DATE NOT NULL,
  pages INT NOT NULL,
  extras INT NOT NULL,
  uploads INT NOT NULL,
  PRIMARY KEY (who, day)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='注销当天的用量，防止注销重来刷额度';
ALTER TABLE hw_usage ADD COLUMN uploads INT NOT NULL DEFAULT 0 COMMENT '传了几次照片，重传、删掉都算';

-- 有一遍看到是没写的：后来说法不一也不给答案
ALTER TABLE hw_item ADD COLUMN seen_blank TINYINT(1) NOT NULL DEFAULT 0 COMMENT '有一遍看到是没写的，拿不准时不给答案';
UPDATE hw_item SET seen_blank=1,answer='',steps='[]' WHERE ai_verdict='blank' AND verdict='blank' AND ai_answer IS NULL;
