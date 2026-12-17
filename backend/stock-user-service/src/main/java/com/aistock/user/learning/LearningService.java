package com.aistock.user.learning;

import static com.aistock.user.learning.LearningRecords.*;

import com.aistock.common.BusinessException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 02/04/05 学习中心：目录搜索数据、收藏、风险自测与知识测验历史。 */
@Service
public class LearningService {
    private static final List<String> BASE_BEGINNER=List.of("indicator-ma","raw-daily","trading-calendar","simulation-ledger");
    private static final List<String> BASE_PRO=List.of("indicator-macd","indicator-rsi","price-adjustment","screening-missing");
    private static final List<String> BASE_HOLDINGS=List.of("simulation-ledger","portfolio-valuation","price-adjustment","simulation-cost");
    private static final List<String> BASE_RESEARCH=List.of("prediction-verification","indicator-macd","portfolio-valuation","raw-daily");
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final PreferenceService preferences;
    private final TransactionTemplate tx;
    private final Clock clock;

    public LearningService(JdbcTemplate db,PlatformTransactionManager manager,ObjectMapper json,PreferenceService preferences,Clock clock){
        this.db=db;this.json=json;this.preferences=preferences;this.clock=clock;this.tx=new TransactionTemplate(manager);
    }

    // ---------- 学习中心与收藏 ----------

    public LearningView learning(UUID owner){
        PreferenceView pref=preferences.view(owner);
        RiskAttempt latest=riskHistory(owner).stream().findFirst().orElse(null);
        String riskLevel=latest==null?null:latest.level();
        return new LearningView(pref.homeMode(),pref.explanationStyle(),riskLevel,latest==null?null:latest.levelLabel(),
                recommendationBasis(pref.homeMode(),riskLevel),recommended(pref.homeMode(),riskLevel),favoriteIds(owner),
                LearningCatalog.categories(),LearningCatalog.articles());
    }

    public FavoriteResult favorite(UUID owner,String articleId,boolean favorite){
        if(articleId==null||!LearningCatalog.exists(articleId))throw invalidArticle();
        tx.executeWithoutResult(status->{
            lock(owner);
            if(favorite)db.update("INSERT IGNORE INTO learning_favorite(user_id,article_id,created_at) VALUES (?,?,?)",owner.toString(),articleId,utc(clock.instant()));
            else db.update("DELETE FROM learning_favorite WHERE user_id=? AND article_id=?",owner.toString(),articleId);
        });
        return new FavoriteResult(articleId,favorite,favoriteIds(owner));
    }

    private List<String> favoriteIds(UUID owner){
        Set<String> stored=new HashSet<>(db.queryForList("SELECT article_id FROM learning_favorite WHERE user_id=?",String.class,owner.toString()));
        return LearningCatalog.orderedIds().stream().filter(stored::contains).toList();
    }

    private static List<String> recommended(String homeMode,String riskLevel){
        LinkedHashSet<String> ids=new LinkedHashSet<>(switch(homeMode){
            case "PRO" -> BASE_PRO;
            case "HOLDINGS" -> BASE_HOLDINGS;
            case "RESEARCH" -> BASE_RESEARCH;
            default -> BASE_BEGINNER;
        });
        if("CONSERVATIVE".equals(riskLevel)){ids.add("indicator-volatility-drawdown");ids.add("simulation-ledger");}
        else if("BALANCED".equals(riskLevel)){ids.add("simulation-order");ids.add("indicator-volume");}
        else if("AGGRESSIVE".equals(riskLevel)){ids.add("simulation-order");ids.add("screening-missing");}
        return ids.stream().filter(LearningCatalog::exists).limit(6).toList();
    }

    private static String recommendationBasis(String homeMode,String riskLevel){
        String base="首页偏好："+homeModeLabel(homeMode);
        if(riskLevel==null)return base+"；尚未完成风险自测，仅按首页偏好排序（自测仅用于调整学习内容）";
        return base+"；最近风险自测："+RiskQuizBank.label(riskLevel)+"（仅用于调整学习内容，不代替正式风险评估）";
    }

    private static String homeModeLabel(String mode){
        return switch(mode){
            case "PRO" -> "专业优先筛选";
            case "HOLDINGS" -> "持仓优先资产";
            case "RESEARCH" -> "研究优先核验";
            default -> "新手优先学习";
        };
    }

    // ---------- 02 风险自测 ----------

    public RiskQuizView riskQuiz(UUID owner){
        List<RiskAttempt> history=riskHistory(owner);
        return new RiskQuizView(RiskQuizBank.VERSION,RiskQuizBank.TITLE,RiskQuizBank.DISCLAIMER,RiskQuizBank.maxRawScore(),
                RiskQuizBank.questions(),RiskQuizBank.scoring(),history.isEmpty()?null:history.get(0),history);
    }

    public RiskAttempt submitRisk(UUID owner,String quizVersion,List<RiskAnswerInput> answers){
        if(!RiskQuizBank.VERSION.equals(quizVersion))throw new BusinessException("RISK_QUIZ_VERSION_MISMATCH","问卷版本已更新，请刷新后重新作答",HttpStatus.CONFLICT);
        Map<String,RiskAnswerInput> byQuestion=validateRiskAnswers(answers);
        int raw=0;
        List<RiskAnswerView> snapshot=new ArrayList<>();
        for(RiskQuestion question:RiskQuizBank.questions()){
            RiskAnswerInput answer=byQuestion.get(question.id());
            RiskOption option=RiskQuizBank.option(question,answer.optionId()).orElseThrow(LearningService::invalidRiskAnswer);
            raw+=option.score();
            snapshot.add(new RiskAnswerView(question.id(),option.id(),option.text(),option.score()));
        }
        int score=BigDecimal.valueOf(raw*100L).divide(BigDecimal.valueOf(RiskQuizBank.maxRawScore()),0,RoundingMode.HALF_UP).intValue();
        RiskBand band=RiskQuizBank.band(score);
        String attemptId=UUID.randomUUID().toString();
        Instant now=clock.instant();
        db.update("INSERT INTO risk_quiz_attempt(user_id,attempt_id,quiz_version,score,level,answers_json,created_at) VALUES (?,?,?,?,?,?,?)",
                owner.toString(),attemptId,quizVersion,score,band.level(),write(snapshot),utc(now));
        return new RiskAttempt(attemptId,quizVersion,score,band.level(),band.label(),snapshot,now);
    }

    private static Map<String,RiskAnswerInput> validateRiskAnswers(List<RiskAnswerInput> answers){
        if(answers==null||answers.size()!=RiskQuizBank.questions().size())throw invalidRiskAnswer();
        Map<String,RiskAnswerInput> byQuestion=new HashMap<>();
        for(RiskAnswerInput answer:answers){
            if(answer==null||answer.questionId()==null||answer.optionId()==null)throw invalidRiskAnswer();
            RiskQuestion question=RiskQuizBank.question(answer.questionId()).orElseThrow(LearningService::invalidRiskAnswer);
            if(byQuestion.putIfAbsent(question.id(),answer)!=null)throw invalidRiskAnswer();
            if(RiskQuizBank.option(question,answer.optionId()).isEmpty())throw invalidRiskAnswer();
        }
        if(byQuestion.size()!=RiskQuizBank.questions().size())throw invalidRiskAnswer();
        return byQuestion;
    }

    private List<RiskAttempt> riskHistory(UUID owner){
        return db.query("SELECT attempt_id,quiz_version,score,level,answers_json,created_at FROM risk_quiz_attempt WHERE user_id=? ORDER BY created_at DESC,attempt_id DESC",
                (rs,n)->new RiskAttempt(rs.getString("attempt_id"),rs.getString("quiz_version"),rs.getInt("score"),rs.getString("level"),
                        RiskQuizBank.label(rs.getString("level")),
                        read(rs.getString("answers_json"),new TypeReference<List<RiskAnswerView>>(){}),
                        utc(rs.getObject("created_at",LocalDateTime.class))),owner.toString());
    }

    // ---------- 05 知识测验 ----------

    public KnowledgeQuizView knowledgeQuiz(UUID owner){
        List<KnowledgeAttempt> history=quizHistory(owner);
        return new KnowledgeQuizView(KnowledgeQuizBank.VERSION,KnowledgeQuizBank.TITLE,KnowledgeQuizBank.NOTICE,
                KnowledgeQuizBank.questions().size(),KnowledgeQuizBank.publicQuestions(),history);
    }

    public KnowledgeAttempt submitKnowledge(UUID owner,String quizVersion,List<KnowledgeAnswerInput> answers){
        if(!KnowledgeQuizBank.VERSION.equals(quizVersion))throw new BusinessException("QUIZ_VERSION_MISMATCH","题库版本已更新，请刷新后重新作答",HttpStatus.CONFLICT);
        Map<String,KnowledgeAnswerInput> byQuestion=validateQuizAnswers(answers);
        List<KnowledgeAttemptAnswer> snapshot=new ArrayList<>();
        int correctCount=0;
        for(KnowledgeQuizBank.BankQuestion question:KnowledgeQuizBank.questions()){
            KnowledgeAnswerInput answer=byQuestion.get(question.id());
            QuizChoice selected=KnowledgeQuizBank.option(question,answer.optionId()).orElseThrow(LearningService::invalidQuizAnswer);
            QuizChoice correct=KnowledgeQuizBank.answer(question);
            boolean isCorrect=selected.id().equals(correct.id());
            if(isCorrect)correctCount++;
            snapshot.add(new KnowledgeAttemptAnswer(question.id(),question.articleId(),question.stem(),selected.id(),selected.text(),
                    correct.id(),correct.text(),isCorrect,question.explanation()));
        }
        int total=KnowledgeQuizBank.questions().size();
        String scorePercent=BigDecimal.valueOf(correctCount*100L).divide(BigDecimal.valueOf(total),4,RoundingMode.HALF_UP).toPlainString();
        String attemptId=UUID.randomUUID().toString();
        Instant now=clock.instant();
        db.update("INSERT INTO learning_quiz_attempt(user_id,attempt_id,quiz_version,total,correct_count,answers_json,created_at) VALUES (?,?,?,?,?,?,?)",
                owner.toString(),attemptId,quizVersion,total,correctCount,write(snapshot),utc(now));
        return new KnowledgeAttempt(attemptId,quizVersion,total,correctCount,scorePercent,correctCount==total,snapshot,now);
    }

    private static Map<String,KnowledgeAnswerInput> validateQuizAnswers(List<KnowledgeAnswerInput> answers){
        if(answers==null||answers.size()!=KnowledgeQuizBank.questions().size())throw invalidQuizAnswer();
        Map<String,KnowledgeAnswerInput> byQuestion=new HashMap<>();
        for(KnowledgeAnswerInput answer:answers){
            if(answer==null||answer.questionId()==null||answer.optionId()==null)throw invalidQuizAnswer();
            KnowledgeQuizBank.BankQuestion question=KnowledgeQuizBank.question(answer.questionId()).orElseThrow(LearningService::invalidQuizAnswer);
            if(byQuestion.putIfAbsent(question.id(),answer)!=null)throw invalidQuizAnswer();
            if(KnowledgeQuizBank.option(question,answer.optionId()).isEmpty())throw invalidQuizAnswer();
        }
        if(byQuestion.size()!=KnowledgeQuizBank.questions().size())throw invalidQuizAnswer();
        return byQuestion;
    }

    private List<KnowledgeAttempt> quizHistory(UUID owner){
        return db.query("SELECT attempt_id,quiz_version,total,correct_count,answers_json,created_at FROM learning_quiz_attempt WHERE user_id=? ORDER BY created_at DESC,attempt_id DESC",
                (rs,n)->{
                    int total=rs.getInt("total"),correct=rs.getInt("correct_count");
                    String percent=BigDecimal.valueOf(correct*100L).divide(BigDecimal.valueOf(total),4,RoundingMode.HALF_UP).toPlainString();
                    return new KnowledgeAttempt(rs.getString("attempt_id"),rs.getString("quiz_version"),total,correct,percent,correct==total,
                            read(rs.getString("answers_json"),new TypeReference<List<KnowledgeAttemptAnswer>>(){}),
                            utc(rs.getObject("created_at",LocalDateTime.class)));
                },owner.toString());
    }

    // ---------- 公共辅助 ----------

    private void lock(UUID owner){
        List<String> rows=db.query("SELECT user_id FROM user_account WHERE user_id=? FOR UPDATE",(rs,n)->rs.getString(1),owner.toString());
        if(rows.isEmpty())throw new BusinessException("AUTH_REQUIRED","请先登录",HttpStatus.UNAUTHORIZED);
    }
    private String write(Object value){
        try{return json.writeValueAsString(value);}
        catch(Exception error){throw new IllegalStateException("无法保存学习记录",error);}
    }
    private <T> T read(String value,TypeReference<T> type){
        try{return json.readValue(value,type);}
        catch(Exception error){throw new IllegalStateException("无法读取学习记录",error);}
    }
    private static LocalDateTime utc(Instant instant){return LocalDateTime.ofInstant(instant,ZoneOffset.UTC);}
    private static Instant utc(LocalDateTime local){return local.toInstant(ZoneOffset.UTC);}
    private static BusinessException invalidArticle(){return new BusinessException("LEARNING_ARTICLE_INVALID","学习条目不存在",HttpStatus.UNPROCESSABLE_ENTITY);}
    private static BusinessException invalidRiskAnswer(){return new BusinessException("RISK_QUIZ_ANSWER_INVALID","请完整、唯一地作答每一道题",HttpStatus.UNPROCESSABLE_ENTITY);}
    private static BusinessException invalidQuizAnswer(){return new BusinessException("QUIZ_ANSWER_INVALID","请完整、唯一地作答每一道题",HttpStatus.UNPROCESSABLE_ENTITY);}
}
