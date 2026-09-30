# 预测服务

模型与预测快照归属。当前仅实现受控联调接口 `GET /internal/v1/diagnostics/instruments/{id}`：经 Feign 读取行情服务，不进行预测。设置与行情服务相同的 `SERVICE_TOKEN`；本机以 `MARKET_URL=http://127.0.0.1:8082` 调用，后续用 Nacos 发现替代固定地址。依赖不可用返回 503 和 traceId，不提供伪造证券。默认端口 8083；在 `backend/` 执行 `mvn -pl stock-prediction-service -am spring-boot:run`。模型发布和五日预测仍未实现。
