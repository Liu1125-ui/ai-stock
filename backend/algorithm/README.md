# 算法与采集组件

FastAPI 提供健康检查、受控 Baostock 采集候选入口和未发布模型时的推理拒绝。采集只产出候选，不直接写业务数据库；正式行情版本由 MS-02 校验并发布。Baostock 适配区分空结果、源错误与超时。只读历史 SQLite 准备工具用于初始化三只已核验样本。当前尚无正式模型权重、预处理器和五交易日预测结果。

执行 python -m pip install -r requirements.txt、python -m pytest tests；启动 uvicorn app.main:app --port 8090。真实在线探测和候选导入记录见 docs/verification-sdd003.md。

SDD-005B候选推理：官方torch2.14.0+cpu与numpy2.5.3，模型挂载/runtime候选到/model-artifacts只读；接口/internal/v1/model-artifacts/validate只供内部迁移验收。验证历史窗口可STALE，但用户新预测必须由MS-03额外核对发布/FRESH。当前没有正式模型发布。
