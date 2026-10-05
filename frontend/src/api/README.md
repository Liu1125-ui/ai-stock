# API 契约

作用：集中定义工程状态、注册、登录、本人资料和管理员用户接口。
实现方法：解析 `{code,message,data,traceId}`，失败不伪造成功数据；写请求先取CSRF，Cookie由浏览器携带，认证变化后刷新CSRF，不存储登录凭据。

行情批量摘要增量字段displayName（可空）、displayNameVerified、listingStatus用于自选名称一致性。前端允许字段缺省以兼容旧服务，缺省视为未核验，不假装真实名称已确认。

models.ts：定义候选清单、不可变评价、推荐head、审核事件及变更请求，沿用Cookie/CSRF认证，不传客户端角色。

predictions.ts：已发布模型、本人预测请求/详情/分页/隐藏接口。网络未知使用原operationId，身份来自会话，接口不接受用户ID/价格。明确区分未接通的解释/校准/事后验证。401沿用全局退出处理。
