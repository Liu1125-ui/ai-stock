package com.aistock.user.learning;

import static com.aistock.user.learning.LearningRecords.*;

import java.util.List;
import java.util.Optional;

/** 风险自测固定问卷 risk-quiz-v1：仅调整学习内容，不代替正式风险评估。 */
public final class RiskQuizBank {
    private RiskQuizBank(){}

    public static final String VERSION="risk-quiz-v1";
    public static final String TITLE="投资学习风险自测";
    public static final String DISCLAIMER="本自测仅用于调整学习内容与阅读顺序，不构成风险测评、投资建议或产品适当性判断，也不代替金融机构的正式风险评估。";

    private static final List<RiskQuestion> QUESTIONS=List.of(
            question("q1","你计划用于股票学习与模拟练习的时间跨度通常是？",
                    option("a","1 年以内",0),option("b","1 至 3 年",1),option("c","3 至 5 年",2),option("d","5 年以上",3)),
            question("q2","如果模拟持仓在一个月内下跌约 10%，你更可能怎么做？",
                    option("a","立即全部卖出，避免继续下跌",0),option("b","卖出大部分，只留少量观察",1),
                    option("c","继续持有并观察后续数据",2),option("d","把它当作长期学习样本并考虑分批加仓",3)),
            question("q3","你能接受的最大账面亏损大致是？",
                    option("a","几乎不能接受任何亏损",0),option("b","5% 以内",1),option("c","10% 至 20%",2),option("d","20% 以上",3)),
            question("q4","你目前的投资或理财经验更接近哪一项？",
                    option("a","几乎没有经验",0),option("b","只接触过货币基金、存款等低波动品种",1),
                    option("c","买过股票或股票型基金",2),option("d","熟悉多种工具并持续复盘",3)),
            question("q5","使用本系统时，你更希望达成什么目标？",
                    option("a","先保住本金，理解基本概念",0),option("b","稳健增值，控制波动",1),
                    option("c","平衡收益与风险，形成自己的方法",2),option("d","追求较高收益，愿意承担较大波动",3)),
            question("q6","面对一则市场消息，你通常如何决策？",
                    option("a","主要听他人推荐或跟风",0),option("b","看新闻、研报或社交讨论",1),
                    option("c","自己查看行情、财报和技术指标",2),option("d","按事先计划执行，并记录和复盘理由",3)),
            question("q7","若某只股票短期快速上涨，你会如何看待？",
                    option("a","担心错过，想马上买入",0),option("b","先小量参与，跟随市场情绪",1),
                    option("c","核对上涨原因、成交量和估值后再决定",2),option("d","检查是否偏离原计划，必要时放弃机会",3))
    );

    private static final List<RiskBand> BANDS=List.of(
            new RiskBand("CONSERVATIVE","保守型",0,39,"优先阅读基础概念、风险提示与规则边界，先理解再练习。"),
            new RiskBand("BALANCED","稳健型",40,69,"在基础内容之上，逐步学习指标、模拟委托和组合估值方法。"),
            new RiskBand("AGGRESSIVE","进取型",70,100,"可以重点学习委托规则、费用、归因与多策略比较，同时保留风险边界。")
    );

    private static final int MAX_RAW=QUESTIONS.stream().mapToInt(question->question.options().stream().mapToInt(RiskOption::score).max().orElse(0)).sum();

    public static int maxRawScore(){return MAX_RAW;}
    public static List<RiskQuestion> questions(){return QUESTIONS;}
    public static List<RiskBand> scoring(){return BANDS;}
    public static Optional<RiskQuestion> question(String id){return QUESTIONS.stream().filter(q->q.id().equals(id)).findFirst();}
    public static Optional<RiskOption> option(RiskQuestion question,String optionId){
        return question.options().stream().filter(option->option.id().equals(optionId)).findFirst();
    }
    public static RiskBand band(int score){
        for(RiskBand band:BANDS)if(score>=band.minScore()&&score<=band.maxScore())return band;
        return score<40?BANDS.get(0):BANDS.get(2);
    }
    public static String label(String level){
        return BANDS.stream().filter(band->band.level().equals(level)).map(RiskBand::label).findFirst().orElse("未知");
    }

    private static RiskOption option(String id,String text,int score){return new RiskOption(id,text,score);}
    private static RiskQuestion question(String id,String text,RiskOption... options){return new RiskQuestion(id,text,List.of(options));}
}
