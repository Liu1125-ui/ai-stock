package com.aistock.prediction.modelevaluation;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.prediction.modelcatalog.ModelRecords;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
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

/** 29/32 模型研究只读接口控制器：会话认证、只读 GET、无 query、trace 透传。 */
class ModelEvaluationControllerTest {
    private ModelEvaluationService service;
    private MockMvc mvc;
    private final ModelRecords.Actor actor=new ModelRecords.Actor(UUID.fromString("11111111-1111-1111-1111-111111111111"),"USER");
    private final UsernamePasswordAuthenticationToken token=new UsernamePasswordAuthenticationToken(actor,null,List.of());

    @BeforeEach void setup(){
        service=mock(ModelEvaluationService.class);
        mvc=MockMvcBuilders.standaloneSetup(new ModelEvaluationController(service))
                .setControllerAdvice(new ApiExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(new ObjectMapper()))
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver(){
                    @Override public boolean supportsParameter(MethodParameter parameter){return Authentication.class.isAssignableFrom(parameter.getParameterType());}
                    @Override public Object resolveArgument(MethodParameter parameter,ModelAndViewContainer container,NativeWebRequest request,WebDataBinderFactory binder){return request.getUserPrincipal();}
                }).build();
    }

    @Test void comparisonAndApplicabilityReturnReadOnlyAggregates() throws Exception {
        var comparison=new ModelEvaluationRecords.ComparisonView("model-comparison-v1","仅展示回顾性验证",List.of(
                new ModelEvaluationRecords.ComparisonItem("m1","transformer-s3-rolling","hash1","ROLLING_HOLDOUT","滚动留出期",
                        null,79,"0.01234567","0.01300000","2025-07-01","2026-09-24","2026-10-03T00:00:00Z")),
                List.of(new ModelEvaluationRecords.ExcludedModel("m2","legacy-model","旧版回顾性开发评价未记录独立留出样本数")));
        var applicability=new ModelEvaluationRecords.ApplicabilityView("model-applicability-v1","仅列示历史统计","规则说明",10,
                List.of(new ModelEvaluationRecords.ApplicabilityGroup("m1","transformer-s3-rolling","UP","强势",3,12,
                        "0.01500000","0.02000000",true,"样本不足（少于10条），仅列统计，不作优劣判断")),
                12,12,2,Map.of("SNAPSHOT_INVALID",2));
        doReturn(comparison).when(service).comparison();
        doReturn(applicability).when(service).applicability();

        mvc.perform(get("/api/v1/model-evaluation/comparison").principal(token).header("X-Trace-Id","trace-pppp"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.traceId").value("trace-pppp"))
                .andExpect(jsonPath("$.data.ruleVersion").value("model-comparison-v1"))
                .andExpect(jsonPath("$.data.items[0].modelId").value("m1"))
                .andExpect(jsonPath("$.data.items[0].scope").value("ROLLING_HOLDOUT"))
                .andExpect(jsonPath("$.data.items[0].sampleCount").value(79))
                .andExpect(jsonPath("$.data.items[0].modelMae").value("0.01234567"))
                .andExpect(jsonPath("$.data.excluded[0].reason").value("旧版回顾性开发评价未记录独立留出样本数"));
        mvc.perform(get("/api/v1/model-evaluation/applicability").principal(token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.ruleVersion").value("model-applicability-v1"))
                .andExpect(jsonPath("$.data.minSamples").value(10))
                .andExpect(jsonPath("$.data.groups[0].marketStateLabel").value("强势"))
                .andExpect(jsonPath("$.data.groups[0].insufficient").value(true))
                .andExpect(jsonPath("$.data.verifiedRecords").value(12))
                .andExpect(jsonPath("$.data.unclassifiedRecords").value(2))
                .andExpect(jsonPath("$.data.unclassifiedReasons.SNAPSHOT_INVALID").value(2));
        verify(service).comparison();
        verify(service).applicability();
    }

    @Test void requiresLoggedInActorAndRejectsQueryAndUnsupportedMethods() throws Exception {
        mvc.perform(get("/api/v1/model-evaluation/comparison")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
        mvc.perform(get("/api/v1/model-evaluation/applicability")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
        var forged=new UsernamePasswordAuthenticationToken("not-actor",null,List.of());
        mvc.perform(get("/api/v1/model-evaluation/comparison").principal(forged)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_REQUIRED"));
        mvc.perform(get("/api/v1/model-evaluation/applicability").principal(forged)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/model-evaluation/comparison").principal(token).queryParam("modelId","m1"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(get("/api/v1/model-evaluation/applicability").principal(token).queryParam("x","1"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(get("/api/v1/model-evaluation/comparison/extra").principal(token)).andExpect(status().isNotFound());
        verifyNoInteractions(service);
    }
}
