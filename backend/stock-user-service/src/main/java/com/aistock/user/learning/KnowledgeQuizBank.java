package com.aistock.user.learning;

import static com.aistock.user.learning.LearningRecords.*;

import java.util.List;
import java.util.Optional;

/** 知识测验题库 quiz-v1：题目关联学习条目，接口不下发正确答案，提交后返回解析快照。 */
public final class KnowledgeQuizBank {
    private KnowledgeQuizBank(){}

    public static final String VERSION="quiz-v1";
    public static final String TITLE="学习中心知识测验";
    public static final String NOTICE="题目关联学习中心条目；提交后评分并展示解析，错题可随时复查。题库更新后历史成绩保留原版本与快照。";

    public record BankQuestion(String id,String articleId,String stem,List<QuizChoice> options,String answerId,String explanation){}

    private static final List<BankQuestion> QUESTIONS=List.of(
            new BankQuestion("k1","indicator-ma","MA5 表示什么？",
                    List.of(new QuizChoice("a","最近 5 个自然日收盘价的平均"),new QuizChoice("b","最近 5 个有成交交易日收盘价的平均"),
                            new QuizChoice("c","最近 5 个交易日的最高价"),new QuizChoice("d","当日成交量除以 5")),
                    "b","MA5 取最近 5 个有成交交易日的收盘价算术平均；停牌日跳过，样本不足时显示“样本不足”。"),
            new BankQuestion("k2","indicator-macd","关于 MACD 的说法，哪一项更准确？",
                    List.of(new QuizChoice("a","MACD 为正就一定上涨"),new QuizChoice("b","MACD 只使用收盘价最高值计算"),
                            new QuizChoice("c","MACD 描述趋势与动能，具有滞后性，不是买卖信号"),new QuizChoice("d","MACD 由成交量单独计算得到")),
                    "c","MACD 比较短期与长期指数移动平均线及信号线，反映已发生的价格变化，具有滞后性，不保证未来方向。"),
            new BankQuestion("k3","indicator-rsi","RSI14 的数值范围与含义是？",
                    List.of(new QuizChoice("a","范围 0 到 100，数值越高表示近期上涨力量相对越强"),new QuizChoice("b","范围 -1 到 1，表示相关系数"),
                            new QuizChoice("c","范围 0 到 100，数值越高表示一定下跌"),new QuizChoice("d","范围不限，等于累计成交额")),
                    "a","RSI 用 0 到 100 表示近期上涨与下跌的相对强弱；偏高不等于马上下跌，偏低也不等于马上反弹。"),
            new BankQuestion("k4","raw-daily","系统默认使用的未复权 RAW 日线有什么特点？",
                    List.of(new QuizChoice("a","已把历史分红送转全部调整到当前价格"),new QuizChoice("b","保留当时实际交易价格，公司行为可能造成前后价格跳变"),
                            new QuizChoice("c","只包含收盘价，不包含成交量"),new QuizChoice("d","是实时盘中价格")),
                    "b","未复权保留当时成交价格；公司行为可能造成前后价格跳变，不同口径不能直接混用。"),
            new BankQuestion("k5","trading-calendar","五日预测的五个目标日如何确定？",
                    List.of(new QuizChoice("a","预测日之后的 5 个自然日"),new QuizChoice("b","预测日之后的 5 个交易日"),
                            new QuizChoice("c","预测原点之前的 5 个交易日"),new QuizChoice("d","每月固定 5 日")),
                    "b","五日预测给出接下来 5 个交易日的参考价格，交易日由交易所日历确定，不是自然日。"),
            new BankQuestion("k6","simulation-ledger","关于模拟账本初始资金，哪一项正确？",
                    List.of(new QuizChoice("a","已有流水后仍可随时直接修改初始资金"),new QuizChoice("b","初始资金只在空账本时设置；已有流水后只能归档并重置后再设置"),
                            new QuizChoice("c","模拟账本与真实持仓共用同一份持仓数据"),new QuizChoice("d","设置初始资金后缺少收盘价也按 0 市值计算")),
                    "b","初始资金只在空账本时设置或修改；已有流水后需归档并重置。模拟账本与真实持仓独立，缺价时估值不完整。"),
            new BankQuestion("k7","simulation-order","模拟委托中的 T+1 规则指什么？",
                    List.of(new QuizChoice("a","委托提交后 1 个自然日自动成交"),new QuizChoice("b","当日买入的股份不能当日卖出，可卖数量按成交日前已持有计算"),
                            new QuizChoice("c","任何委托都必须次日撤销"),new QuizChoice("d","卖出数量必须是 100 股整数倍")),
                    "b","T+1 表示当日买入的股份不能当日卖出；买入数量须为 100 股整数倍，卖出可为任意正整数且不超过可卖数量。"),
            new BankQuestion("k8","portfolio-valuation","真实组合估值日某只持仓缺少有效收盘价时，系统如何处理？",
                    List.of(new QuizChoice("a","用 0 代替收盘价并照常计算收益率"),new QuizChoice("b","沿用前一交易日的市值"),new QuizChoice("c","标记估值不完整，市值与权益留空显示“—”，不计入收益曲线"),
                            new QuizChoice("d","直接删除该持仓")),
                    "c","缺价时估值标记为不完整，市值与权益为 NULL 并显示“—”，不填零也不沿用前值，不完整估值不计入曲线。")
    );

    public static List<KnowledgeQuestion> publicQuestions(){
        return QUESTIONS.stream().map(q->new KnowledgeQuestion(q.id(),q.articleId(),q.stem(),q.options())).toList();
    }
    public static List<BankQuestion> questions(){return QUESTIONS;}
    public static Optional<BankQuestion> question(String id){return QUESTIONS.stream().filter(q->q.id().equals(id)).findFirst();}
    public static Optional<QuizChoice> option(BankQuestion question,String optionId){
        return question.options().stream().filter(option->option.id().equals(optionId)).findFirst();
    }
    public static QuizChoice answer(BankQuestion question){
        return question.options().stream().filter(option->option.id().equals(question.answerId())).findFirst().orElseThrow();
    }
}
