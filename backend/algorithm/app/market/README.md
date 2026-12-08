# 行情采集适配
Baostock SDK在单个短命工作进程中串行调用，返回带来源的候选；父进程控制总超时。Java行情服务负责校验及发布。不会把源错误当成空行情。

AKShare候选通道使用新浪A股日线与交易日历。构建时以 INSTALL_AKSHARE=true 安装固定依赖，运行时以 AKSHARE_COLLECTION_ENABLED=true 启用。通过已有内部收集接口显式指定 provider=akshare，返回带独立来源标识的未复权候选。仅当输入交易日完整且字段通过校验时返回候选。当前候选用于学术验证，未接入正式发布、自动切换或预测输入。
