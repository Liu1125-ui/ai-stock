# API 契约

作用：集中定义工程状态、注册、登录、本人资料和管理员用户接口。
实现方法：解析 `{code,message,data,traceId}`，失败不伪造成功数据；写请求先取CSRF，Cookie由浏览器携带，认证变化后刷新CSRF，不存储登录凭据。
