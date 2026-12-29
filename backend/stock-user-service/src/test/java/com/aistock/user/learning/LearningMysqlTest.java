package com.aistock.user.learning;

import static com.aistock.user.learning.LearningRecords.*;
import static org.junit.jupiter.api.Assertions.*;

import com.aistock.common.BusinessException;
import com.aistock.user.support.AuthDatabaseFixture;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;

/** E 批隔离 MySQL（13316/stock_user_test）：偏好、学习收藏、风险自测、知识测验与推荐。 */
@Tag("mysql")
class LearningMysqlTest {
    private final AuthDatabaseFixture f=new AuthDatabaseFixture();
    private final ObjectMapper json=new ObjectMapper();
    private final PlatformTransactionManager tx=new DataSourceTransactionManager(f.jdbc().getDataSource());
    private final PreferenceService preferences=new PreferenceService(f.jdbc(),tx,f.clock());
    private final LearningService learning=new LearningService(f.jdbc(),tx,json,preferences,f.clock());

    private UUID user(){
        UUID id=UUID.randomUUID();
        f.jdbc().update("INSERT INTO user_account(user_id,email,email_normalized,email_verified_at,password_hash,role_code,status,nickname,credential_version,created_at) VALUES (?,?,?,now(3),'fixture','USER','ENABLED','fixture',1,now(3))",
                id.toString(),id+"@example.com",id+"@example.com");
        return id;
    }
    private static BusinessException error(Runnable action,String code,int status){
        BusinessException error=assertThrows(BusinessException.class,action::run);
        assertEquals(code,error.code());
        assertEquals(status,error.status().value());
        return error;
    }
    private static List<RiskAnswerInput> riskAll(String optionId){
        return RiskQuizBank.questions().stream().map(q->new RiskAnswerInput(q.id(),optionId)).toList();
    }
    private static List<KnowledgeAnswerInput> quizAll(boolean correct){
        return KnowledgeQuizBank.questions().stream().map(q->new KnowledgeAnswerInput(q.id(),correct?q.answerId():"a".equals(q.answerId())?"b":"a")).toList();
    }

    @Test void preferencesSupportDefaultsSkipSaveResetRevisionConflictAndIsolation(){
        UUID owner=user(),other=user(),skipped=user();
        PreferenceView initial=preferences.view(owner);
        assertEquals(new PreferenceView("BEGINNER","PLAIN","PENDING",false,0),initial);
        // GET 不写行。
        assertEquals(0,f.jdbc().queryForObject("select count(*) from user_preference where user_id=?",Integer.class,owner.toString()));

        PreferenceView saved=preferences.save(owner,"PRO","PRO",0);
        assertEquals(new PreferenceView("PRO","PRO","SAVED",true,1),saved);
        assertEquals("PRO",f.jdbc().queryForObject("select home_mode from user_preference where user_id=?",String.class,owner.toString()));
        assertEquals(0,preferences.view(other).revision());
        assertEquals("PENDING",preferences.view(other).onboardingState());

        // 修订冲突与非法输入。
        error(()->preferences.save(owner,"RESEARCH","PLAIN",0),"REVISION_CONFLICT",409);
        error(()->preferences.save(owner,"BAD","PLAIN",1),"PREFERENCE_INPUT_INVALID",422);
        error(()->preferences.save(owner,"PRO","BAD",1),"PREFERENCE_INPUT_INVALID",422);
        error(()->preferences.save(owner,"PRO","PLAIN",-1),"PREFERENCE_INPUT_INVALID",422);
        error(()->preferences.reset(owner,-1),"PREFERENCE_INPUT_INVALID",422);
        error(()->preferences.reset(owner,0),"REVISION_CONFLICT",409);

        // 保存后跳过幂等且不改 revision。
        PreferenceView skippedAfterSave=preferences.skip(owner);
        assertEquals(new PreferenceView("PRO","PRO","SAVED",true,1),skippedAfterSave);

        // 首次跳过：保持默认、记录 SKIPPED、只改一次 revision。
        PreferenceView firstSkip=preferences.skip(skipped);
        assertEquals(new PreferenceView("BEGINNER","PLAIN","SKIPPED",false,1),firstSkip);
        assertEquals(firstSkip,preferences.skip(skipped));

        // 恢复默认：恢复 BEGINNER/PLAIN，revision+1，customized=false。
        PreferenceView restored=preferences.reset(owner,1);
        assertEquals(new PreferenceView("BEGINNER","PLAIN","SAVED",false,2),restored);
        // 偏好不影响权限、角色、状态与既有数据。
        f.jdbc().update("insert into position_book(user_id,revision,updated_at) values(?,1,now(3)) on duplicate key update revision=1",owner.toString());
        assertEquals("USER",f.jdbc().queryForObject("select role_code from user_account where user_id=?",String.class,owner.toString()));
        assertEquals("ENABLED",f.jdbc().queryForObject("select status from user_account where user_id=?",String.class,owner.toString()));
        assertEquals(1,f.jdbc().queryForObject("select count(*) from position_book where user_id=?",Integer.class,owner.toString()));
        assertEquals(new PreferenceView("BEGINNER","PLAIN","PENDING",false,0),preferences.view(other));
    }

    @Test void favoritesAreIdempotentOrderedValidatedAndIsolated(){
        UUID owner=user(),other=user();
        assertEquals(List.of(),learning.learning(owner).favoriteIds());
        FavoriteResult added=learning.favorite(owner,"indicator-macd",true);
        assertEquals(new FavoriteResult("indicator-macd",true,List.of("indicator-macd")),added);
        // 重复收藏幂等。
        assertEquals(added,learning.favorite(owner,"indicator-macd",true));
        // 目录顺序返回（indicator-ma 在 macd 之前）。
        FavoriteResult reordered=learning.favorite(owner,"indicator-ma",true);
        assertEquals(List.of("indicator-ma","indicator-macd"),reordered.favoriteIds());
        assertEquals(2,f.jdbc().queryForObject("select count(*) from learning_favorite where user_id=?",Integer.class,owner.toString()));
        // 取消收藏幂等。
        FavoriteResult removed=learning.favorite(owner,"indicator-ma",false);
        assertEquals(List.of("indicator-macd"),removed.favoriteIds());
        assertEquals(List.of("indicator-macd"),learning.favorite(owner,"indicator-ma",false).favoriteIds());
        // 未知条目拒绝且不写入。
        error(()->learning.favorite(owner,"not-exists",true),"LEARNING_ARTICLE_INVALID",422);
        error(()->learning.favorite(owner,"../bad",true),"LEARNING_ARTICLE_INVALID",422);
        // 账号隔离。
        assertEquals(List.of(),learning.learning(other).favoriteIds());
        assertTrue(learning.learning(owner).articles().size()>=14);
        assertEquals(4,learning.learning(owner).categories().size());
        assertTrue(learning.learning(owner).recommendationBasis().contains("尚未完成风险自测"));
    }

    @Test void riskQuizScoresNormalizesStoresHistoryAndValidates(){
        UUID owner=user(),other=user();
        RiskQuizView view=learning.riskQuiz(owner);
        assertEquals("risk-quiz-v1",view.version());
        assertEquals(7,view.questions().size());
        assertEquals(21,view.maxRawScore());
        assertTrue(view.disclaimer().contains("不代替"));
        assertNull(view.latest());
        assertEquals(3,view.scoring().size());
        assertEquals(40,view.scoring().get(1).minScore());
        assertTrue(view.questions().stream().allMatch(q->q.options().size()==4));
        assertEquals(List.of("indicator-ma","raw-daily","trading-calendar","simulation-ledger"),learning.learning(owner).recommendedIds());
        assertNull(learning.learning(owner).latestRiskLevel());

        RiskAttempt low=learning.submitRisk(owner,"risk-quiz-v1",riskAll("a"));
        assertEquals(0,low.score());
        assertEquals("CONSERVATIVE",low.level());
        assertEquals("保守型",low.levelLabel());
        assertEquals(7,low.answers().size());
        assertEquals("a",low.answers().get(0).optionId());
        assertEquals(Instant.parse("2026-09-30T00:00:00Z"),low.createdAt());
        // 保守型推荐追加风险与账本基础条目。
        assertEquals(List.of("indicator-ma","raw-daily","trading-calendar","simulation-ledger","indicator-volatility-drawdown"),learning.learning(owner).recommendedIds());
        assertEquals("CONSERVATIVE",learning.learning(owner).latestRiskLevel());

        f.clock().advance(Duration.ofSeconds(1));
        RiskAttempt high=learning.submitRisk(owner,"risk-quiz-v1",riskAll("d"));
        assertEquals(100,high.score());
        assertEquals("AGGRESSIVE",high.level());
        assertEquals("进取型",high.levelLabel());

        f.clock().advance(Duration.ofSeconds(1));
        RiskAttempt middle=learning.submitRisk(owner,"risk-quiz-v1",riskAll("c"));
        assertEquals(67,middle.score());
        assertEquals("BALANCED",middle.level());
        assertEquals("稳健型",middle.levelLabel());

        RiskQuizView after=learning.riskQuiz(owner);
        assertEquals(middle.attemptId(),after.latest().attemptId());
        assertEquals(3,after.history().size());
        assertEquals(List.of(middle.attemptId(),high.attemptId(),low.attemptId()),after.history().stream().map(RiskAttempt::attemptId).toList());
        assertEquals(List.of("稳健型","进取型","保守型"),after.history().stream().map(RiskAttempt::levelLabel).toList());
        assertTrue(learning.learning(owner).recommendationBasis().contains("稳健型"));
        assertTrue(learning.learning(owner).recommendedIds().contains("simulation-order"));
        // 其他账号隔离。
        assertNull(learning.riskQuiz(other).latest());
        assertEquals(0,learning.riskQuiz(other).history().size());

        // 版本、缺题、多题、重复、未知题/选项。
        error(()->learning.submitRisk(owner,"risk-quiz-v0",riskAll("a")),"RISK_QUIZ_VERSION_MISMATCH",409);
        error(()->learning.submitRisk(owner,"risk-quiz-v1",List.of(new RiskAnswerInput("q1","a"))),"RISK_QUIZ_ANSWER_INVALID",422);
        List<RiskAnswerInput> missing=new ArrayList<>(riskAll("a"));missing.remove(missing.size()-1);
        error(()->learning.submitRisk(owner,"risk-quiz-v1",missing),"RISK_QUIZ_ANSWER_INVALID",422);
        List<RiskAnswerInput> duplicate=new ArrayList<>(riskAll("a"));duplicate.set(1,new RiskAnswerInput("q1","b"));
        error(()->learning.submitRisk(owner,"risk-quiz-v1",duplicate),"RISK_QUIZ_ANSWER_INVALID",422);
        List<RiskAnswerInput> unknownQuestion=new ArrayList<>(riskAll("a"));unknownQuestion.set(0,new RiskAnswerInput("qX","a"));
        error(()->learning.submitRisk(owner,"risk-quiz-v1",unknownQuestion),"RISK_QUIZ_ANSWER_INVALID",422);
        List<RiskAnswerInput> unknownOption=new ArrayList<>(riskAll("a"));unknownOption.set(0,new RiskAnswerInput("q1","z"));
        error(()->learning.submitRisk(owner,"risk-quiz-v1",unknownOption),"RISK_QUIZ_ANSWER_INVALID",422);
        assertEquals(3,learning.riskQuiz(owner).history().size());
    }

    @Test void knowledgeQuizGradesSnapshotsAnswersAndKeepsOldVersionHistory(){
        UUID owner=user(),other=user();
        KnowledgeQuizView view=learning.knowledgeQuiz(owner);
        assertEquals("quiz-v1",view.version());
        assertEquals(8,view.total());
        assertEquals(8,view.questions().size());
        assertTrue(view.history().isEmpty());
        assertTrue(view.notice().contains("历史成绩保留"));
        // 题目接口不包含正确答案与解析。
        String publicJson;
        try{publicJson=json.writeValueAsString(view.questions());}catch(Exception e){throw new RuntimeException(e);}
        assertFalse(publicJson.contains("answerId"));
        assertFalse(publicJson.contains("explanation"));
        assertTrue(view.questions().stream().allMatch(q->LearningCatalog.exists(q.articleId())));
        assertEquals(4,view.questions().stream().filter(q->q.id().equals("k1")).findFirst().orElseThrow().options().size());

        KnowledgeAttempt perfect=learning.submitKnowledge(owner,"quiz-v1",quizAll(true));
        assertEquals(8,perfect.correctCount());
        assertEquals(8,perfect.total());
        assertEquals("100.0000",perfect.scorePercent());
        assertTrue(perfect.allCorrect());
        assertEquals(8,perfect.answers().size());
        assertTrue(perfect.answers().stream().allMatch(KnowledgeAttemptAnswer::correct));
        assertTrue(perfect.answers().stream().allMatch(a->!a.explanation().isBlank()&&LearningCatalog.exists(a.articleId())));

        // 错题复查快照：k1 选错，其余正确。
        f.clock().advance(Duration.ofSeconds(1));
        List<KnowledgeAnswerInput> wrong=new ArrayList<>(quizAll(true));
        wrong.set(0,new KnowledgeAnswerInput("k1","a"));
        KnowledgeAttempt mixed=learning.submitKnowledge(owner,"quiz-v1",wrong);
        assertEquals(7,mixed.correctCount());
        assertEquals("87.5000",mixed.scorePercent());
        assertFalse(mixed.allCorrect());
        KnowledgeAttemptAnswer first=mixed.answers().get(0);
        assertFalse(first.correct());
        assertEquals("k1",first.questionId());
        assertEquals("indicator-ma",first.articleId());
        assertEquals("a",first.selectedOptionId());
        assertEquals("b",first.correctOptionId());
        assertFalse(first.selectedText().isBlank());
        assertFalse(first.correctText().isBlank());
        assertEquals("MA5 取最近 5 个有成交交易日的收盘价算术平均；停牌日跳过，样本不足时显示“样本不足”。",first.explanation());

        // 模拟旧题库版本历史：写入 quiz-v0 快照后仍保留并返回原版本与快照。
        String oldAnswers="[{\"questionId\":\"k1\",\"articleId\":\"indicator-ma\",\"stem\":\"旧题\",\"selectedOptionId\":\"a\",\"selectedText\":\"旧选项\",\"correctOptionId\":\"b\",\"correctText\":\"旧正确\",\"correct\":false,\"explanation\":\"旧解析\"}]";
        String oldAttempt=UUID.randomUUID().toString();
        f.jdbc().update("INSERT INTO learning_quiz_attempt(user_id,attempt_id,quiz_version,total,correct_count,answers_json,created_at) VALUES (?,?,?,?,?,?,?)",
                owner.toString(),oldAttempt,"quiz-v0",1,0,oldAnswers,java.time.LocalDateTime.of(2026,9,29,0,0));
        KnowledgeQuizView updated=learning.knowledgeQuiz(owner);
        assertEquals(3,updated.history().size());
        KnowledgeAttempt legacy=updated.history().stream().filter(a->a.attemptId().equals(oldAttempt)).findFirst().orElseThrow();
        assertEquals("quiz-v0",legacy.quizVersion());
        assertEquals(0,legacy.correctCount());
        assertEquals("0.0000",legacy.scorePercent());
        assertEquals("旧题",legacy.answers().get(0).stem());
        assertEquals("旧解析",legacy.answers().get(0).explanation());
        // 当前题库版本仍为 quiz-v1，历史不影响当前题目。
        assertEquals("quiz-v1",updated.version());
        // 账号隔离。
        assertTrue(learning.knowledgeQuiz(other).history().isEmpty());

        // 版本、缺题、重复、未知题/选项。
        error(()->learning.submitKnowledge(owner,"quiz-v0",quizAll(true)),"QUIZ_VERSION_MISMATCH",409);
        List<KnowledgeAnswerInput> missing=new ArrayList<>(quizAll(true));missing.remove(missing.size()-1);
        error(()->learning.submitKnowledge(owner,"quiz-v1",missing),"QUIZ_ANSWER_INVALID",422);
        List<KnowledgeAnswerInput> duplicate=new ArrayList<>(quizAll(true));duplicate.set(1,new KnowledgeAnswerInput("k1","a"));
        error(()->learning.submitKnowledge(owner,"quiz-v1",duplicate),"QUIZ_ANSWER_INVALID",422);
        List<KnowledgeAnswerInput> unknownQuestion=new ArrayList<>(quizAll(true));unknownQuestion.set(0,new KnowledgeAnswerInput("kX","a"));
        error(()->learning.submitKnowledge(owner,"quiz-v1",unknownQuestion),"QUIZ_ANSWER_INVALID",422);
        List<KnowledgeAnswerInput> unknownOption=new ArrayList<>(quizAll(true));unknownOption.set(0,new KnowledgeAnswerInput("k1","z"));
        error(()->learning.submitKnowledge(owner,"quiz-v1",unknownOption),"QUIZ_ANSWER_INVALID",422);
        assertEquals(3,learning.knowledgeQuiz(owner).history().size());
    }

    @Test void recommendationsFollowPreferenceModesAndExplainBasis(){
        UUID owner=user();
        assertEquals(List.of("indicator-ma","raw-daily","trading-calendar","simulation-ledger"),learning.learning(owner).recommendedIds());
        assertEquals("PRO",preferences.save(owner,"PRO","PRO",0).homeMode());
        LearningView pro=learning.learning(owner);
        assertEquals("PRO",pro.homeMode());
        assertEquals(List.of("indicator-macd","indicator-rsi","price-adjustment","screening-missing"),pro.recommendedIds());
        assertTrue(pro.recommendationBasis().contains("专业优先筛选"));
        preferences.save(owner,"HOLDINGS","PLAIN",1);
        assertEquals(List.of("simulation-ledger","portfolio-valuation","price-adjustment","simulation-cost"),learning.learning(owner).recommendedIds());
        preferences.save(owner,"RESEARCH","PLAIN",2);
        assertEquals(List.of("prediction-verification","indicator-macd","portfolio-valuation","raw-daily"),learning.learning(owner).recommendedIds());
        assertEquals("PLAIN",learning.learning(owner).explanationStyle());
        // 处于不同偏好下的最新风险自测只追加学习推荐。
        learning.submitRisk(owner,"risk-quiz-v1",riskAll("d"));
        List<String> aggressive=learning.learning(owner).recommendedIds();
        assertTrue(aggressive.contains("simulation-order"));
        assertTrue(aggressive.contains("screening-missing"));
        assertTrue(aggressive.size()<=6);
        assertTrue(aggressive.stream().distinct().count()==aggressive.size());
    }
}
