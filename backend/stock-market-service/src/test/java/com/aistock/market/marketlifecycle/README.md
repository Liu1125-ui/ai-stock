# 生命周期数据库回归

作用：验证V14升级到V15及全量新库迁移、不可变旧数据和凭据约束。实现方法：仅使用127.0.0.1:13316隔离MySQL中的固定专用schema stock_market_lifecycle_migration_test；Flyway clean仅用于这个测试schema，禁止读取生产连接。真正命令并发互锁测试由后续仓储阶段补充。
