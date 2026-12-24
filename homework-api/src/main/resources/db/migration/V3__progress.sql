ALTER TABLE hw_item ADD COLUMN settled TINYINT(1) NOT NULL DEFAULT 0 COMMENT '没写的题，家长说补好了';
ALTER TABLE hw_practice ADD COLUMN result TINYINT NULL COMMENT '练完自己点的：1 做对，0 没做对，空 还没说';
