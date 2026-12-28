package com.aistock.user.learning;

import static com.aistock.user.learning.LearningRecords.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 学习中心固定只读目录（指标、行情、模拟规则、预测与组合）；不承诺收益，不把指标写成买卖信号。 */
public final class LearningCatalog {
    private LearningCatalog(){}

    private static final List<LearningCategory> CATEGORIES=List.of(
            new LearningCategory("INDICATOR","指标"),
            new LearningCategory("MARKET","行情"),
            new LearningCategory("SIMULATION","模拟规则"),
            new LearningCategory("PREDICTION","预测与组合"));

    private static final List<LearningArticle> ARTICLES=List.of(
            article("indicator-ma","INDICATOR","MA 移动平均线",
                    List.of("MA","MA5","MA10","MA20","均线","移动平均","收盘价"),
                    "把最近若干个有成交交易日的收盘价取平均，用来观察一段时间内的价格重心。",
                    new LearningSection("它是什么","MA5、MA10、MA20 分别把最近 5、10、20 个有成交交易日的收盘价相加再取平均，得到一条随时间变化的曲线。"),
                    new LearningSection("怎么读","短期均线更贴近近期价格，长期均线变化更平缓。样本不足时页面显示“样本不足”，停牌日跳过；均线只描述历史价格，不是买卖信号。")),
            article("indicator-macd","INDICATOR","MACD 趋势与动能",
                    List.of("MACD","DIF","DEA","金叉","死叉","动能","趋势"),
                    "比较短期与长期指数移动平均线，观察趋势方向与动能的相对变化。",
                    new LearningSection("构成","MACD 默认使用 12、26、9 参数：先比较 12 日和 26 日指数移动平均线得到差值（DIF），再与 9 期信号线（DEA）对照。"),
                    new LearningSection("怎么读","DIF 与 DEA 的差距和柱体变化反映动能强弱，但指标具有滞后性，只描述已经发生的价格变化，不保证未来方向。")),
            article("indicator-rsi","INDICATOR","RSI 相对强弱",
                    List.of("RSI","RSI14","超买","超卖","强弱"),
                    "用 0 到 100 的数值表示一段时间内上涨与下跌力量的相对强弱。",
                    new LearningSection("计算口径","系统默认使用 14 日周期平滑计算 RSI14：近期上涨幅度相对越大，数值越接近 100；下跌越强，数值越接近 0。"),
                    new LearningSection("使用边界","RSI 偏高说明近期涨幅相对较大，并不等于马上会下跌；偏低也不等于马上会反弹。应结合行情日期与其他信息理解。")),
            article("indicator-volume","INDICATOR","成交量与量价关系",
                    List.of("成交量","放量","缩量","量价","换手"),
                    "成交量记录一个交易日内成交的股数，用来观察价格变化有多少交易参与。",
                    new LearningSection("放量还是缩量","把当日成交量与此前若干交易日的平均成交量对比：明显放大称为放量，明显缩小称为缩量。缺少成交量时不计算。"),
                    new LearningSection("怎么读","价格与成交量需要结合看：上涨放量、上涨缩量、下跌放量含义不同，但都不能单独作为交易依据。")),
            article("indicator-volatility-drawdown","INDICATOR","波动率与最大回撤",
                    List.of("波动率","回撤","风险","标准差","区间"),
                    "波动率衡量价格变化的剧烈程度，最大回撤衡量从前期高点到其后低点的最大跌幅。",
                    new LearningSection("波动率","系统用区间内日收益率的总体标准差衡量波动，并按区间长度展示；它描述历史波动，不代表未来风险。"),
                    new LearningSection("最大回撤","最大回撤 = (前期高点 - 其后低点) / 前期高点。它只反映已经发生的价格回落，不预测下一次调整幅度。")),
            article("raw-daily","MARKET","日线与未复权口径",
                    List.of("日线","RAW","未复权","收盘价","开盘价","公司行为"),
                    "日线记录一个交易日的开盘、最高、最低、收盘与成交量；系统默认使用未复权价格。",
                    new LearningSection("未复权是什么","未复权保留当时实际交易价格。公司分红、送转等行为发生时，历史价格不会自动调整，因此前后对比可能出现跳变。"),
                    new LearningSection("页面标注","行情页会标明价格口径、数据来源、行情版本与截止日期。不同口径不能直接混用来计算收益。")),
            article("trading-calendar","MARKET","交易日历与预测原点",
                    List.of("交易日","日历","预测原点","五日预测","停牌"),
                    "交易日由交易所日历决定；五日预测给出的是接下来 5 个交易日，不是 5 个自然日。",
                    new LearningSection("预测原点","预测原点是一次预测使用的最后一个已发布交易日，输入窗口不包含原点之后的任何行情。"),
                    new LearningSection("停牌与缺失","停牌日或缺少已发布日线的交易日会单独标注，不拿旧价格冒充新数据；日历服务不可用时相关判断会提示不可用。")),
            article("price-adjustment","MARKET","复权与未复权",
                    List.of("复权","前复权","后复权","除权","除息","公司行为"),
                    "复权用于在分红送转前后保持价格序列可比；未复权反映当时真实成交价格。",
                    new LearningSection("区别","未复权是当时实际交易价格；前复权把历史价格调整到当前口径，后复权把后续价格调整到历史口径。页面使用的口径会明确标注。"),
                    new LearningSection("注意","不同口径的收益率、均线和区间高低点不能直接比较；系统内预测与模拟规则默认采用未复权 RAW 日线。")),
            article("screening-missing","MARKET","多条件选股与缺失数据",
                    List.of("选股","筛选","缺失","停牌","数据不足","条件"),
                    "多条件选股在同一交易日快照上按统一规则筛选，并单独列出未参与或缺失的证券原因。",
                    new LearningSection("同一口径","选股需要统一行情日期与规则；无行情、停牌、日期落后或数据不足的证券会说明原因，不直接算作满足条件或不满足条件。"),
                    new LearningSection("结果解读","筛选结果只是按条件列出的候选，不代表未来收益；特征评分描述历史量价特征，不是上涨概率。")),
            article("simulation-ledger","SIMULATION","模拟账本与初始资金",
                    List.of("模拟账本","初始资金","现金","总资产","收益率","归档"),
                    "模拟账本只记录本人填写的虚拟买卖流水，与真实持仓、估值历史和真实下单完全独立。",
                    new LearningSection("初始资金","空账本时可以设置模拟资金，按账号保存；已有流水后不能直接修改，只能归档并重置后重新设置。"),
                    new LearningSection("现金与总资产","模拟现金 = 初始资金 - 累计买入成本 + 累计卖出所得；总资产 = 模拟现金 + 持仓市值。缺少持仓收盘价时估值不完整，不计算总资产和收益率。")),
            article("simulation-order","SIMULATION","模拟委托、冻结与 T+1",
                    List.of("委托","限价","冻结","T+1","撤销","失效","成交"),
                    "模拟委托与补记成交不同：委托先提交并冻结资金或可卖股数，再按下一交易日开盘价判断是否成交。",
                    new LearningSection("冻结与成交","买入委托冻结限价金额及费用上限，卖出委托冻结可卖股数。目标交易日开盘价满足限价且交易条件可核实时才模拟成交，否则当日失效。"),
                    new LearningSection("T+1 与撤销","当日买入的股份不能当日卖出；未成交委托可撤销，撤销与成交并发只能有一个生效，重试应复用原委托号。")),
            article("simulation-cost","SIMULATION","费用、成交校验与复盘口径",
                    List.of("费用","佣金","印花税","过户费","胜率","盈亏比","权益曲线"),
                    "模拟交易会记录买卖费用，并在复盘时按固定口径统计胜率、盈亏比与权益曲线。",
                    new LearningSection("成交校验","新增流水须有该股当日已发布 RAW 日线、未停牌，且成交价在当日最低价与最高价之间；买入数量为 100 股整数倍，卖出可为任意正整数且不超过可卖数量。"),
                    new LearningSection("复盘指标","胜率按有效卖出事件中实现盈利的比例统计；权益曲线只在实际有可用收盘价的日期估值，缺失日期不补值，最大回撤是权益从高点到其后低点的最大跌幅。")),
            article("prediction-verification","PREDICTION","五日预测与核验",
                    List.of("五日预测","核验","目标交易日","价格不变基线","MAE","方向命中率"),
                    "五日预测给出未来 5 个交易日的参考价格；目标日行情可用后再按相同口径核验。",
                    new LearningSection("预测与基线","价格不变基线假设预测原点收盘价在五个目标日保持不变，用同一股票、同一起点和同一目标日与模型比较。"),
                    new LearningSection("核验口径","目标交易日实际行情可用后，用原预测原点价格与相同股本口径的实际收盘价比较；MAE 越小表示平均偏离越小，但不同样本与口径不能直接横比，预测不构成收益承诺。")),
            article("portfolio-valuation","PREDICTION","组合账本估值与收益归因",
                    List.of("组合账本","估值","缺价","净值","TWR","回撤","归因","基准"),
                    "真实组合账本按日保存估值，并把净值变化拆成行情、持仓变动、分红、费用、更正与外部现金流。",
                    new LearningSection("缺价处理","估值日任一持仓缺少有效收盘价时标记为不完整，市值与权益留空并显示“—”，不填零也不沿用前值；不完整估值不计入收益曲线。"),
                    new LearningSection("收益与归因","时间加权收益率按区间扣除入金、出金后的净值变化链式计算；归因逐项相加应与扣除外部现金流后的权益变化一致，基准对照按共同日期比较并披露指数类型。"))
    );

    private static final Map<String,LearningArticle> BY_ID=index();

    private static LearningArticle article(String id,String category,String title,List<String> keywords,String summary,LearningSection... sections){
        return new LearningArticle(id,category,title,keywords,summary,List.of(sections));
    }

    private static Map<String,LearningArticle> index(){
        Map<String,LearningArticle> map=new LinkedHashMap<>();
        for(LearningArticle article:ARTICLES)map.put(article.id(),article);
        return Map.copyOf(map);
    }

    public static List<LearningCategory> categories(){return CATEGORIES;}
    public static List<LearningArticle> articles(){return ARTICLES;}
    public static Optional<LearningArticle> find(String id){return id==null?Optional.empty():Optional.ofNullable(BY_ID.get(id));}
    public static boolean exists(String id){return id!=null&&BY_ID.containsKey(id);}
    public static List<String> orderedIds(){return ARTICLES.stream().map(LearningArticle::id).toList();}
}
