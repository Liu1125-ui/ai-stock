# 通知服务

预警与消息归属。当前只有进程健康和工程状态端点，业务实现按后续 SDD 增量添加。独立启动：在 `backend/` 执行 `mvn -pl stock-notification-service -am spring-boot:run`；默认端口 8085，可用环境变量覆盖。此端点不得标注为行情或预测完成。
