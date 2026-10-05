# 工程入口 Java 包

应用入口与工程状态接口。后续按业务切片增加代码，不为目录图生成空类。使用 Actuator `/actuator/health` 只检查进程。

SDD-005C：模型路由使用具体白名单转发至MS-03，保留Cookie/Origin/CSRF并去除客户端角色及内部凭据；POST在读取时限制64KiB，依赖异常按统一错误返回。

用户预测：ForecastPublicClient使用独立Feign子上下文185秒读期限，只有predictions精确GET/POST/OPTIONS路由；过滤所有客户端服务/角色头，仅page查询透传。其他业务仍保留既有短超时。前端Nginx预测路由190秒，配合内部有限步骤，重复POST由MS03请求键去重。
