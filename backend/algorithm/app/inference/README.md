# 候选模型推理：artifacts校验固定制品与安全strict重载，contracts校验固定窗口及六列转换，engine执行候选五点与十进制换算。模型发布权在MS-03；本模块不是用户预测任务。

http.py先认证与限1MiB，再在线程池占单槽45秒子进程；worker.py安全封装错误和五点结果。健康的CONFIGURED仅说明已配置候选根目录，不代表模型已发布或所有候选可用；/infer仍拒绝未发布。

inspect内部接口：只接受artifactId/manifestHash，沿用认证、1MiB与单槽工作子进程，安全strict重载返回元数据供MS-03登记/发布复核；不修改manifest或权重，不代表发布或生成预测。
