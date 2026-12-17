package com.aistock.user.learning;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.common.BusinessException;
import com.aistock.user.session.Identity;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import static com.aistock.user.learning.LearningRecords.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** E 批控制器：本人会话、严格 JSON/嵌套字段、无 query、请求体上限与业务错误映射。 */
class BatchEControllersTest {
    private final ObjectMapper json=new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final Identity identity=new Identity(UUID.fromString("11111111-1111-1111-1111-111111111111"),"USER",false,1);
    private final UsernamePasswordAuthenticationToken token=new UsernamePasswordAuthenticationToken(identity,null,List.of());
    private PreferenceService preferences;
    private LearningService learning;
    private MockMvc mvc;

    @BeforeEach void setup(){
        preferences=mock(PreferenceService.class);
        learning=mock(LearningService.class);
        mvc=MockMvcBuilders.standaloneSetup(new PreferenceController(preferences,json),new LearningController(learning,json))
                .setControllerAdvice(new ApiExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(json))
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver(){
                    @Override public boolean supportsParameter(MethodParameter parameter){return Authentication.class.isAssignableFrom(parameter.getParameterType());}
                    @Override public Object resolveArgument(MethodParameter parameter,ModelAndViewContainer container,NativeWebRequest request,WebDataBinderFactory binder){return request.getUserPrincipal();}
                }).build();
    }

    private static PreferenceView pref(){return new PreferenceView("PRO","PRO","SAVED",true,2);}
    private static String riskBody(String prefix){
        StringBuilder answers=new StringBuilder();
        for(int i=1;i<=7;i++){
            if(i>1)answers.append(',');
            answers.append("{\"questionId\":\"q").append(i).append("\",\"optionId\":\"a\"}");
        }
        return "{"+prefix+"\"quizVersion\":\"risk-quiz-v1\",\"answers\":["+answers+"]}";
    }
    private static String quizBody(){
        StringBuilder answers=new StringBuilder();
        for(int i=1;i<=8;i++){
            if(i>1)answers.append(',');
            answers.append("{\"questionId\":\"k").append(i).append("\",\"optionId\":\"a\"}");
        }
        return "{\"quizVersion\":\"quiz-v1\",\"answers\":["+answers+"]}";
    }

    @Test void preferenceReadsWritesSkipResetWithStrictJsonAndErrors() throws Exception {
        doReturn(pref()).when(preferences).view(identity.userId());
        doReturn(pref()).when(preferences).save(identity.userId(),"PRO","PRO",1);
        doReturn(pref()).when(preferences).skip(identity.userId());
        doReturn(pref()).when(preferences).reset(identity.userId(),2);

        mvc.perform(get("/api/v1/users/me/preferences").principal(token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.data.homeMode").value("PRO"))
                .andExpect(jsonPath("$.data.explanationStyle").value("PRO"))
                .andExpect(jsonPath("$.data.onboardingState").value("SAVED"))
                .andExpect(jsonPath("$.data.customized").value(true))
                .andExpect(jsonPath("$.data.revision").value(2));
        mvc.perform(put("/api/v1/users/me/preferences").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"homeMode\":\"PRO\",\"explanationStyle\":\"PRO\",\"revision\":1}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.revision").value(2));
        verify(preferences).save(identity.userId(),"PRO","PRO",1);
        mvc.perform(post("/api/v1/users/me/preferences/skip").principal(token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.onboardingState").value("SAVED"));
        mvc.perform(post("/api/v1/users/me/preferences/skip").principal(token).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isOk());
        verify(preferences,times(2)).skip(identity.userId());
        mvc.perform(post("/api/v1/users/me/preferences/reset").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"revision\":2}"))
                .andExpect(status().isOk());
        verify(preferences).reset(identity.userId(),2);

        // 认证、query、严格字段、类型、大小与尾随内容。
        for(String call:new String[]{"GET /api/v1/users/me/preferences","PUT /api/v1/users/me/preferences","POST /api/v1/users/me/preferences/skip","POST /api/v1/users/me/preferences/reset"}){
            String method=call.substring(0,call.indexOf(' ')),path=call.substring(call.indexOf(' ')+1);
            var builder=switch(method){case "GET"->get(path);case "PUT"->put(path);default->post(path);};
            mvc.perform(builder.contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
        }
        mvc.perform(get("/api/v1/users/me/preferences").principal(token).queryParam("userId","x"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        for(String body:new String[]{
                "{}",
                "{\"homeMode\":\"PRO\",\"explanationStyle\":\"PRO\"}",
                "{\"homeMode\":\"PRO\",\"explanationStyle\":\"PRO\",\"revision\":1,\"extra\":true}",
                "{\"homeMode\":\"PRO\",\"homeMode\":\"PRO\",\"explanationStyle\":\"PRO\",\"revision\":1}",
                "{\"homeMode\":\"PRO\",\"explanationStyle\":\"PRO\",\"revision\":\"1\"}",
                "{\"homeMode\":1,\"explanationStyle\":\"PRO\",\"revision\":1}",
                "{\"homeMode\":\"PRO\",\"explanationStyle\":\"PRO\",\"revision\":1.5}",
                "{\"homeMode\":\"PRO\",\"explanationStyle\":\"PRO\",\"revision\":1} trailing",
                "[]"}){
            mvc.perform(put("/api/v1/users/me/preferences").principal(token).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        mvc.perform(put("/api/v1/users/me/preferences").principal(token).queryParam("x","1")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"homeMode\":\"PRO\",\"explanationStyle\":\"PRO\",\"revision\":1}"))
                .andExpect(status().isBadRequest());
        mvc.perform(put("/api/v1/users/me/preferences").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"homeMode\":\""+"x".repeat(2100)+"\"}"))
                .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));
        mvc.perform(post("/api/v1/users/me/preferences/skip").principal(token).contentType(MediaType.APPLICATION_JSON).content("{\"extra\":1}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/preferences/skip").principal(token).queryParam("x","1"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/preferences/reset").principal(token).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        doThrow(new BusinessException("PREFERENCE_INPUT_INVALID","偏好选项无效",HttpStatus.UNPROCESSABLE_ENTITY))
                .when(preferences).reset(identity.userId(),-1);
        mvc.perform(post("/api/v1/users/me/preferences/reset").principal(token).contentType(MediaType.APPLICATION_JSON).content("{\"revision\":-1}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("PREFERENCE_INPUT_INVALID"));

        // 业务错误映射。
        doThrow(new BusinessException("REVISION_CONFLICT","偏好已更新，请刷新后重试",HttpStatus.CONFLICT))
                .when(preferences).save(identity.userId(),"PRO","PRO",0);
        mvc.perform(put("/api/v1/users/me/preferences").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"homeMode\":\"PRO\",\"explanationStyle\":\"PRO\",\"revision\":0}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REVISION_CONFLICT"));
        doThrow(new BusinessException("PREFERENCE_INPUT_INVALID","偏好选项无效",HttpStatus.UNPROCESSABLE_ENTITY))
                .when(preferences).save(identity.userId(),"BAD","PRO",0);
        mvc.perform(put("/api/v1/users/me/preferences").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"homeMode\":\"BAD\",\"explanationStyle\":\"PRO\",\"revision\":0}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("PREFERENCE_INPUT_INVALID"));
    }

    @Test void learningFavoritesAndReadsMapStrictJsonAndErrors() throws Exception {
        LearningView view=new LearningView("BEGINNER","PLAIN",null,null,"basis",List.of("indicator-ma"),List.of("indicator-ma"),
                List.of(new LearningCategory("INDICATOR","指标")),List.of(new LearningArticle("indicator-ma","INDICATOR","MA",List.of("MA"),"summary",List.of(new LearningSection("h","t")))));
        doReturn(view).when(learning).learning(identity.userId());
        doReturn(new FavoriteResult("indicator-ma",true,List.of("indicator-ma"))).when(learning).favorite(identity.userId(),"indicator-ma",true);

        mvc.perform(get("/api/v1/users/me/learning").principal(token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.homeMode").value("BEGINNER"))
                .andExpect(jsonPath("$.data.articles[0].id").value("indicator-ma"))
                .andExpect(jsonPath("$.data.recommendedIds[0]").value("indicator-ma"));
        mvc.perform(post("/api/v1/users/me/learning/favorites").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"articleId\":\"indicator-ma\",\"favorite\":true}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.favorite").value(true))
                .andExpect(jsonPath("$.data.favoriteIds[0]").value("indicator-ma"));
        verify(learning).favorite(identity.userId(),"indicator-ma",true);

        mvc.perform(get("/api/v1/users/me/learning").queryParam("q","MA"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/users/me/learning").principal(token).queryParam("q","MA"))
                .andExpect(status().isBadRequest());
        for(String body:new String[]{"{}","{\"articleId\":\"indicator-ma\"}","{\"articleId\":\"indicator-ma\",\"favorite\":\"true\"}",
                "{\"articleId\":\"indicator-ma\",\"favorite\":true,\"extra\":1}","{\"articleId\":\"indicator-ma\",\"favorite\":true,\"favorite\":true}",
                "{\"articleId\":\"\",\"favorite\":true}","{\"articleId\":\"indicator-ma\",\"favorite\":true} trailing"}){
            mvc.perform(post("/api/v1/users/me/learning/favorites").principal(token).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(post("/api/v1/users/me/learning/favorites").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"articleId\":\""+"x".repeat(2100)+"\",\"favorite\":true}"))
                .andExpect(status().isPayloadTooLarge());
        doThrow(new BusinessException("LEARNING_ARTICLE_INVALID","学习条目不存在",HttpStatus.UNPROCESSABLE_ENTITY))
                .when(learning).favorite(identity.userId(),"missing",true);
        mvc.perform(post("/api/v1/users/me/learning/favorites").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"articleId\":\"missing\",\"favorite\":true}"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("LEARNING_ARTICLE_INVALID"));
    }

    @Test void riskAndKnowledgeSubmissionsValidateStrictNestedJsonAndMapErrors() throws Exception {
        RiskAttempt risk=new RiskAttempt("attempt-1","risk-quiz-v1",0,"CONSERVATIVE","保守型",
                List.of(new RiskAnswerView("q1","a","1 年以内",0)),Instant.parse("2026-09-30T00:00:00Z"));
        doReturn(risk).when(learning).submitRisk(eq(identity.userId()),eq("risk-quiz-v1"),anyList());
        KnowledgeAttempt attempt=new KnowledgeAttempt("attempt-2","quiz-v1",8,8,"100.0000",true,
                List.of(new KnowledgeAttemptAnswer("k1","indicator-ma","stem","b","B","b","B",true,"explain")),Instant.parse("2026-09-30T00:00:00Z"));
        doReturn(attempt).when(learning).submitKnowledge(eq(identity.userId()),eq("quiz-v1"),anyList());
        RiskQuizView quizView=new RiskQuizView("risk-quiz-v1","title","disclaimer",21,List.of(),List.of(),null,List.of());
        KnowledgeQuizView knowledgeView=new KnowledgeQuizView("quiz-v1","title","notice",8,List.of(),List.of());
        doReturn(quizView).when(learning).riskQuiz(identity.userId());
        doReturn(knowledgeView).when(learning).knowledgeQuiz(identity.userId());

        mvc.perform(get("/api/v1/users/me/risk-quiz").principal(token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.version").value("risk-quiz-v1"))
                .andExpect(jsonPath("$.data.maxRawScore").value(21));
        mvc.perform(get("/api/v1/users/me/quiz").principal(token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.version").value("quiz-v1"))
                .andExpect(jsonPath("$.data.total").value(8));
        mvc.perform(post("/api/v1/users/me/risk-quiz/attempts").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content(riskBody("")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.attemptId").value("attempt-1"))
                .andExpect(jsonPath("$.data.createdAt").value("2026-09-30T00:00:00Z"));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<RiskAnswerInput>> riskCaptor=ArgumentCaptor.forClass((Class)List.class);
        verify(learning).submitRisk(eq(identity.userId()),eq("risk-quiz-v1"),riskCaptor.capture());
        assertEquals(7,riskCaptor.getValue().size());
        assertEquals(new RiskAnswerInput("q1","a"),riskCaptor.getValue().get(0));
        assertEquals(new RiskAnswerInput("q7","a"),riskCaptor.getValue().get(6));

        mvc.perform(post("/api/v1/users/me/quiz-attempts").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content(quizBody()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.correctCount").value(8))
                .andExpect(jsonPath("$.data.scorePercent").value("100.0000"));
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<KnowledgeAnswerInput>> quizCaptor=ArgumentCaptor.forClass((Class)List.class);
        verify(learning).submitKnowledge(eq(identity.userId()),eq("quiz-v1"),quizCaptor.capture());
        assertEquals(8,quizCaptor.getValue().size());

        // 严格嵌套字段、缺字段、重复键、尾随、query、认证与大小。
        for(String body:new String[]{
                "{}","{\"quizVersion\":\"risk-quiz-v1\"}","{\"answers\":[]}",
                "{\"quizVersion\":\"risk-quiz-v1\",\"answers\":{}}",
                "{\"quizVersion\":\"risk-quiz-v1\",\"answers\":[{\"questionId\":\"q1\"}]}",
                "{\"quizVersion\":\"risk-quiz-v1\",\"answers\":[{\"questionId\":\"q1\",\"optionId\":\"a\",\"extra\":1}]}",
                "{\"quizVersion\":\"risk-quiz-v1\",\"answers\":[{\"questionId\":\"q1\",\"questionId\":\"q1\",\"optionId\":\"a\"}]}",
                "{\"quizVersion\":\"risk-quiz-v1\",\"quizVersion\":\"risk-quiz-v1\",\"answers\":[]}",
                "{\"quizVersion\":\"risk-quiz-v1\",\"answers\":[1]}",
                "{\"quizVersion\":\"\",\"answers\":[]}",
                riskBody("")+" trailing"}){
            mvc.perform(post("/api/v1/users/me/risk-quiz/attempts").principal(token).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
        for(String body:new String[]{"{}","{\"quizVersion\":\"quiz-v1\",\"answers\":[{\"questionId\":\"k1\",\"optionId\":\"a\",\"x\":1}]}","{\"quizVersion\":\"quiz-v1\",\"answers\":[]} trailing"}){
            mvc.perform(post("/api/v1/users/me/quiz-attempts").principal(token).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(get("/api/v1/users/me/risk-quiz").principal(token).queryParam("x","1")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/users/me/quiz").principal(token).queryParam("x","1")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/quiz-attempts").principal(token).contentType(MediaType.APPLICATION_JSON).content(quizBody()+" ")).andExpect(status().isOk());
        mvc.perform(post("/api/v1/users/me/quiz-attempts").queryParam("x","1").principal(token).contentType(MediaType.APPLICATION_JSON).content(quizBody()))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/risk-quiz/attempts").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"quizVersion\":\"risk-quiz-v1\",\"answers\":\""+"x".repeat(8200)+"\"}"))
                .andExpect(status().isPayloadTooLarge()).andExpect(jsonPath("$.code").value("PAYLOAD_TOO_LARGE"));
        for(String path:new String[]{"/api/v1/users/me/risk-quiz","/api/v1/users/me/quiz"}){
            mvc.perform(get(path)).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
        }
        mvc.perform(post("/api/v1/users/me/risk-quiz/attempts").contentType(MediaType.APPLICATION_JSON).content(riskBody("")))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/users/me/quiz-attempts").contentType(MediaType.APPLICATION_JSON).content(quizBody()))
                .andExpect(status().isUnauthorized());

        // 业务错误映射：版本冲突 409、答案非法 422。
        doThrow(new BusinessException("RISK_QUIZ_VERSION_MISMATCH","问卷版本已更新，请刷新后重新作答",HttpStatus.CONFLICT))
                .when(learning).submitRisk(eq(identity.userId()),eq("risk-quiz-v0"),anyList());
        mvc.perform(post("/api/v1/users/me/risk-quiz/attempts").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content(riskBody("").replace("risk-quiz-v1","risk-quiz-v0")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("RISK_QUIZ_VERSION_MISMATCH"));
        doThrow(new BusinessException("QUIZ_ANSWER_INVALID","请完整、唯一地作答每一道题",HttpStatus.UNPROCESSABLE_ENTITY))
                .when(learning).submitKnowledge(eq(identity.userId()),eq("quiz-v1"),anyList());
        mvc.perform(post("/api/v1/users/me/quiz-attempts").principal(token)
                        .contentType(MediaType.APPLICATION_JSON).content(quizBody()))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("QUIZ_ANSWER_INVALID"));
    }
}
