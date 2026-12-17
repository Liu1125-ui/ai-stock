# quotation

作用与实现：日线和指标值类型。实现：不可变record承载BigDecimal原始事实，接口视图另投影字符串。

AnalysisEvidenceController：内部服务认证后，按指定RAW行情版本和日期范围复用统一指标查询，为MS03提供可追溯分析依据；不能由前端上传指标代替。

SDD010B3 Task3B：计算证据读取/派生发布接入MarketEvidenceGate.local短事务校验，按业务凭据固定RAW；外部采集在事务外，发布前再次校验。门禁默认关闭，实际owner转发和完整上线仍在后续阶段，历史快照与只读元数据保留。

RawDailyController / RawDailyService（阶段 3）：`GET /internal/v1/market/raw-daily?instrumentId=&from=&to=`，由 CandidateRequestFilter 校验唯一服务 token；只读查询当前 baostock RAW head 的 `market_daily_bar` 区间，返回 `state=NO_DATA|EMPTY|AVAILABLE`、versionId 与 bars（date 字符串、open/high/low/close、tradeStatus）。不接受额外/重复查询参数，不写库、不经网关、不接入证据门禁；供用户服务模拟账本 T+1/整手/行情校验与阶段 4 历史收盘读取使用。

IndexDailyController / IndexDailyService（阶段 4）：`GET /internal/v1/market/index-daily?indexId=&from=&to=`，同一内部鉴权与精确 query；`CSI_300` 合并最新 `expanded_daily_version`（`SHI000300`）与 `index_market_snapshot` 快照、重叠优先 expanded，`SSE_COMPOSITE` 仅用快照；返回 `state=AVAILABLE|EMPTY|NO_DATA`、source 与升序收盘点。只读、不补值、不写库，供用户服务模拟账本基准读取。
