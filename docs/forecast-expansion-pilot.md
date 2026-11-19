# 扩股候选模型验证

首只试点为贵州茅台 SH600519，复用当前已审核的 Transformer 权重。

1. 使用一次真实行情采集冻结未复权、后复权日线和交易日历。以来源文件和模型清单的摘要标识复算输入。
2. 使用正式的 60 日六特征输入校验。测试窗口必须晚于训练与验证期，目标区间不得重叠。记录五日预测相对收益、实际收益、价格不变基线、样本数和数据排除原因。
3. 扩股制品采用独立版本，引用原制品的标识、清单摘要和权重摘要，绑定逐股证据。算法端和模型登记端都要验证这些绑定。旧格式保留原校验；现有模板文件参与制品运行时摘要，修改入口时需要回归检查所有现有版本。
4. 扩股版本登记为待审后，先测试可用股票、未覆盖股票和旧记录复读，再由正常发布流程开放。扩股证据的技术验证与是否上线是两个操作。

本阶段先交付可复算的逐股证据和试点验收结果。

## 复算命令

在项目根目录运行，Python 路径可换成已安装本项目算法依赖的解释器。源文件是算法行情采集返回的完整 JSON 响应，应与证据一同保留。

    $env:PYTHONPATH = (Resolve-Path backend/algorithm).Path
    python -m app.training.stock_expansion --artifact-root runtime/model-artifacts --artifact-id transformer-s3-2023-seed43-9a96167ecb00234d --manifest-hash 6894c7d52ba9a3968ef1f85cd0923b3d249a376281f79d752a0fe460d09f97d6 --source runtime/stock-expansion-sh600519-20261119/source.json --from 2025-01-02 --through 2026-11-18

## 贵州茅台试点结果

历史目标期至 2026-11-18，78 个五日目标区间未重叠。五日合计平均绝对误差为 1.6158 个百分点，价格不变基线为 1.6350 个百分点。第 5 日单独比较时，模型误差为 2.1368 个百分点，基线为 2.1295 个百分点。证据文件两次复算内容相同，摘要为 45373b16206b371b7a60657bd9546223155acfbf656e576d6f28fb5831083d24。

此证据仅用于后续准备扩股制品和登记，当前系统未从本文件自动开放预测。

## 生成和登记扩股制品

    $env:PYTHONPATH = (Resolve-Path backend/algorithm).Path
    python -m app.inference.expansion_artifacts --root runtime/model-artifacts --evidence runtime/stock-expansion-sh600519-20261119/evidence.json

扩股制品保存独立清单和证据，权重由旧制品引用。登记请求使用 STOCK_EXPANSION，sourceHash 对应证据文件的 SHA-256，expansion 传入清单中相同的股票、回测区间、窗口数和指标。算法服务重新验证旧权重、证据摘要和逐窗口统计，预测服务核对登记内容。原有制品仍按原始契约读取。

本机试点制品 transformer-s3-expansion-sh600519-6071ba8490b09809 已登记为待审核。算法候选接口用正式的贵州茅台输入返回五个预测点，使用中信证券输入返回范围不匹配。重复登记返回同一版本，待审版本的正式发布查询返回 MODEL_NOT_PUBLISHED。旧推荐模型不变。
