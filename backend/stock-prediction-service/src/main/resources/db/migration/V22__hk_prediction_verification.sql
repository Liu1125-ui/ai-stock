CREATE TABLE hk_prediction_verification (
  entry_id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
  prediction_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  actual_version_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  due_through DATE NOT NULL,
  verified_count TINYINT NOT NULL,
  result_json JSON NOT NULL,
  UNIQUE KEY uk_hk_prediction_actual (prediction_id, actual_version_id),
  KEY ix_hk_prediction_latest (prediction_id, verified_count, due_through, entry_id),
  CHECK (verified_count BETWEEN 0 AND 5)
) ENGINE=InnoDB;
