路由目录：使用 Vue Router 的 history 模式，页面按路由延迟加载；身份鉴权待用户业务实施。

新增 /market/:id/predict 五交易日预测、/predictions 本人历史，均requiresAuth；历史对象权限由后端本人校验，不能靠路由参数或前端角色保护。
