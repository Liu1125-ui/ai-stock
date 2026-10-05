# 事后验证测试

作用：检验复权口径、有效样本分母、固定快照、精度与非法输入；隔离MySQL测试验证追加版本、幂等回执、过期与当前指针。HTTP测试校验服务认证在解析前、请求和响应限额、固定版本身份与完整正文超时。

方法：mvn -B -f backend/pom.xml -pl stock-prediction-service -am -Pauth-integration,cli-build verify；或scripts/check-auth-task1.ps1完成五服务回归。MySQL必须stock_prediction_test，禁止在业务库插入模拟预测。纯计算与网络fixture不代表外部实际行情验收。
