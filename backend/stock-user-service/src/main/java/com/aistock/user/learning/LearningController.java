package com.aistock.user.learning;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.common.TraceIds;
import com.aistock.user.session.Identity;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import static com.aistock.user.learning.LearningRecords.*;

/** 02/04/05 学习中心接口：本人会话、严格 JSON、无 query。 */
@RestController
@RequestMapping("/api/v1/users/me")
public class LearningController {
    private static final int MAX_FAVORITE_BYTES=2048,MAX_SUBMISSION_BYTES=8192,MAX_ANSWERS=50;
    private final LearningService learning;
    private final ObjectMapper json;

    public LearningController(LearningService learning,ObjectMapper mapper){
        this.learning=learning;
        this.json=mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    }

    @GetMapping("/learning")
    public ApiResponse<LearningView> learning(Authentication auth,HttpServletRequest request){
        Identity who=owner(auth);noQuery(request);
        return ok(learning.learning(who.userId()),request);
    }

    @PostMapping("/learning/favorites")
    public ApiResponse<FavoriteResult> favorite(Authentication auth,HttpServletRequest request){
        Identity who=owner(auth);noQuery(request);
        JsonNode node=body(request,MAX_FAVORITE_BYTES);
        exactFields(node,Set.of("articleId","favorite"));
        String articleId=text(node,"articleId",64);
        JsonNode favorite=node.get("favorite");
        if(favorite==null||!favorite.isBoolean())throw malformed();
        return ok(learning.favorite(who.userId(),articleId,favorite.booleanValue()),request);
    }

    @GetMapping("/risk-quiz")
    public ApiResponse<RiskQuizView> riskQuiz(Authentication auth,HttpServletRequest request){
        Identity who=owner(auth);noQuery(request);
        return ok(learning.riskQuiz(who.userId()),request);
    }

    @PostMapping("/risk-quiz/attempts")
    public ApiResponse<RiskAttempt> submitRisk(Authentication auth,HttpServletRequest request){
        Identity who=owner(auth);noQuery(request);
        Submission submission=submission(request);
        List<RiskAnswerInput> answers=submission.answers().stream().map(a->new RiskAnswerInput(a.questionId(),a.optionId())).toList();
        return ok(learning.submitRisk(who.userId(),submission.quizVersion(),answers),request);
    }

    @GetMapping("/quiz")
    public ApiResponse<KnowledgeQuizView> quiz(Authentication auth,HttpServletRequest request){
        Identity who=owner(auth);noQuery(request);
        return ok(learning.knowledgeQuiz(who.userId()),request);
    }

    @PostMapping("/quiz-attempts")
    public ApiResponse<KnowledgeAttempt> submitQuiz(Authentication auth,HttpServletRequest request){
        Identity who=owner(auth);noQuery(request);
        Submission submission=submission(request);
        List<KnowledgeAnswerInput> answers=submission.answers().stream().map(a->new KnowledgeAnswerInput(a.questionId(),a.optionId())).toList();
        return ok(learning.submitKnowledge(who.userId(),submission.quizVersion(),answers),request);
    }

    private record AnswerPair(String questionId,String optionId){}
    private record Submission(String quizVersion,List<AnswerPair> answers){}

    private Submission submission(HttpServletRequest request){
        JsonNode node=body(request,MAX_SUBMISSION_BYTES);
        exactFields(node,Set.of("quizVersion","answers"));
        String quizVersion=text(node,"quizVersion",24);
        JsonNode array=node.get("answers");
        if(array==null||!array.isArray()||array.size()>MAX_ANSWERS)throw malformed();
        List<AnswerPair> answers=new ArrayList<>();
        for(JsonNode item:array){
            if(item==null||!item.isObject())throw malformed();
            exactFields(item,Set.of("questionId","optionId"));
            answers.add(new AnswerPair(text(item,"questionId",64),text(item,"optionId",64)));
        }
        return new Submission(quizVersion,answers);
    }

    private JsonNode body(HttpServletRequest request,int maxBytes){
        try{
            byte[] bytes=request.getInputStream().readNBytes(maxBytes+1);
            if(bytes.length>maxBytes)throw new BusinessException("PAYLOAD_TOO_LARGE","请求体超过大小限制",HttpStatus.PAYLOAD_TOO_LARGE);
            if(bytes.length==0||new String(bytes,StandardCharsets.UTF_8).trim().isEmpty())throw malformed();
            JsonNode node=json.readTree(bytes);
            if(node==null||!node.isObject())throw malformed();
            return node;
        }catch(BusinessException error){throw error;}
        catch(Exception error){throw malformed();}
    }
    private static void exactFields(JsonNode node,Set<String> allowed){
        var names=new HashSet<String>();
        node.fieldNames().forEachRemaining(names::add);
        if(names.size()!=node.size()||!allowed.equals(names))throw malformed();
    }
    private static String text(JsonNode node,String field,int maxLength){
        JsonNode value=node.get(field);
        if(value==null||!value.isTextual()||value.asText().isBlank()||value.asText().length()>maxLength)throw malformed();
        return value.asText();
    }
    private static Identity owner(Authentication auth){
        if(auth==null||!auth.isAuthenticated()||!(auth.getPrincipal() instanceof Identity identity))
            throw new BusinessException("AUTH_REQUIRED","请先登录",HttpStatus.UNAUTHORIZED);
        return identity;
    }
    private static void noQuery(HttpServletRequest request){if(!request.getParameterMap().isEmpty())throw malformed();}
    private static BusinessException malformed(){return new BusinessException("VALIDATION_FAILED","学习请求格式不正确",HttpStatus.BAD_REQUEST);}
    private static <T> ApiResponse<T> ok(T data,HttpServletRequest request){return ApiResponse.success(data,TraceIds.normalize(request.getHeader("X-Trace-Id")));}
}
