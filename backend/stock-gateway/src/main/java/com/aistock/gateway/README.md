# 工程入口 Java 包

应用入口与工程状态接口。后续按业务切片增加代码，不为目录图生成空类。使用 Actuator `/actuator/health` 只检查进程。

SDD-005C：模型路由使用具体白名单转发至MS-03，保留Cookie/Origin/CSRF并去除客户端角色及内部凭据；POST在读取时限制64KiB，依赖异常按统一错误返回。
