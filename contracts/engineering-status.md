# 工程状态契约

`GET /api/v1/system/status` 返回 `{code:"OK",message:"成功",data:{component,phase:"ENGINEERING_SCAFFOLD"},traceId}`。它只说明进程接口可达。算法 `POST /internal/v1/infer` 在未配置已发布模型时返回 HTTP 503，不返回假预测。
