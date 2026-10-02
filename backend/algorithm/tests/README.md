# 算法与采集契约测试

执行 python -m pytest tests -q -p no:cacheprovider。测试覆盖无已审核模型时拒绝伪造预测、Baostock 正常/空数据/错误/超时和只读候选准备边界；假 SDK 测试不证明在线源持续可用。实际联网探测另见 docs/verification-sdd003.md。
