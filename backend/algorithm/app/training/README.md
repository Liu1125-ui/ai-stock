五日 Transformer 离线工作器入口。核对固定样本指纹，使用 2023 训练、2024 验证选轮次和 2025 留出股票评价。输出权重与损失指标，发布仍由模型管理负责。

训练执行接口默认关闭。启用时，算法进程需要持久可写的 TRAINING_EXECUTION_ROOT，及只读的 TRAINING_DATA_ROOT、TRAINING_DATA_MANIFEST。预设配置二选一：TRAINING_PRESET_FILE 指向原单文件，或 TRAINING_PRESET_DIRECTORY 指向多预设目录。目录内的文件以内容 SHA-256 加 .json 命名；训练请求必须同时匹配内容指纹、预设编号与数据指纹。调度进程按原任务编号查询并核对执行令牌及两个指纹。算法子进程继承独占锁，进程退出后才能为中断任务确定终态。无法确认结果时，调度继续保留执行槽。

候选登记需要配置 TRAINING_CANDIDATE_ROOT。训练结果经过已有 ArtifactStore 严格加载，候选目录供算法服务的 MODEL_ARTIFACT_ROOT 读取。隔离配置中两者指向同一个专用目录。调度将候选交给预测服务现有内部登记入口，模型状态为 PENDING，发布仍走管理员审核。
