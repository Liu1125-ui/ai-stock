package com.aistock.user.watchlist;

import com.aistock.common.ApiExceptionHandler;
import com.aistock.user.session.Identity;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.util.List;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class BatchCControllersTest {
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final Identity identity = new Identity(UUID.randomUUID(), "USER", false, 1);
    private final UsernamePasswordAuthenticationToken token = new UsernamePasswordAuthenticationToken(identity, null, List.of());
    private ScreeningService screening;
    private WatchlistGroups groups;
    private WatchlistNotes notes;
    private MockMvc mvc;

    @BeforeEach void setup() {
        screening = mock(ScreeningService.class);
        groups = mock(WatchlistGroups.class);
        notes = mock(WatchlistNotes.class);
        mvc = MockMvcBuilders.standaloneSetup(new ScreeningController(screening, json),
                        new WatchlistGroupsController(groups, json), new WatchlistNotesController(notes, json))
                .setControllerAdvice(new ApiExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(json))
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver() {
                    @Override public boolean supportsParameter(MethodParameter parameter) { return Authentication.class.isAssignableFrom(parameter.getParameterType()); }
                    @Override public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer container, NativeWebRequest request, WebDataBinderFactory binder) { return request.getUserPrincipal(); }
                }).build();
    }

    private String text(org.springframework.test.web.servlet.MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
    }
    private String code(org.springframework.test.web.servlet.MvcResult result) throws Exception {
        return json.readTree(text(result)).path("code").asText();
    }

    @Test void screeningEndpointsRejectUnknownFieldsQueryAndMalformedBodies() throws Exception {
        var plan = new ScreeningService.Plan(UUID.randomUUID().toString(), "趋势", List.of("ma"), false,
                java.time.Instant.parse("2026-12-16T02:00:00Z"), java.time.Instant.parse("2026-12-16T02:00:00Z"));
        doReturn(List.of(plan)).when(screening).plans(any());
        mvc.perform(get("/api/v1/users/me/screening-plans").principal(token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].name").value("趋势"));
        mvc.perform(get("/api/v1/users/me/screening-plans?x=1").principal(token))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        mvc.perform(post("/api/v1/users/me/screening-plans").principal(token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"趋势\",\"rules\":[\"ma\"],\"extra\":1}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/screening-plans").principal(token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"趋势\",\"name\":\"重复\",\"rules\":[\"ma\"]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/screening-plans").principal(token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"趋势\",\"rules\":[\"ma\"]} trailing"))
                .andExpect(status().isBadRequest());
        doReturn(new ScreeningService.Plan(UUID.randomUUID().toString(), "趋势", List.of("ma"), false,
                java.time.Instant.parse("2026-12-16T02:00:00Z"), java.time.Instant.parse("2026-12-16T02:00:00Z")))
                .when(screening).savePlan(any(), any());
        mvc.perform(post("/api/v1/users/me/screening-plans").principal(token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"趋势\",\"rules\":[\"ma\"],\"modelOnly\":true}"))
                .andExpect(status().isOk());
        verify(screening).savePlan(any(), eq(new ScreeningService.PlanInput(null, "趋势", List.of("ma"), true)));
        mvc.perform(post("/api/v1/users/me/screening-plans").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"趋势\",\"rules\":[\"ma\"]}"))
                .andExpect(status().isUnauthorized());
        doThrow(new com.aistock.common.BusinessException("VALIDATION_FAILED", "选股方案或执行记录格式不正确", org.springframework.http.HttpStatus.BAD_REQUEST))
                .when(screening).deletePlan(any(), eq("abc"));
        mvc.perform(delete("/api/v1/users/me/screening-plans/abc").principal(token)).andExpect(status().isBadRequest());
        doThrow(new com.aistock.common.BusinessException("RESOURCE_NOT_FOUND", "选股方案不存在", org.springframework.http.HttpStatus.NOT_FOUND))
                .when(screening).deletePlan(any(), any());
        mvc.perform(delete("/api/v1/users/me/screening-plans/" + UUID.randomUUID()).principal(token))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/users/me/screening-runs").principal(token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"runId\":\"" + UUID.randomUUID() + "\",\"rules\":[\"ma\"],\"tradeDate\":\"2026-12-16\",\"scanned\":1,\"participated\":1,\"missing\":0,\"hits\":[{\"id\":\"SH600030\",\"rules\":[\"ma\"],\"extra\":1}]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/screening-runs").principal(token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"runId\":\"" + UUID.randomUUID() + "\",\"rules\":[\"ma\"],\"tradeDate\":\"2026-12-16\",\"scanned\":1,\"participated\":1,\"missing\":0,\"hits\":[{\"id\":\"SH600030\",\"rules\":[\"ma\"]}]}"))
                .andExpect(status().isOk());
    }

    @Test void groupAndNoteEndpointsValidateFieldsAndQuery() throws Exception {
        var state = new WatchlistGroups.State(List.of(), List.of());
        doReturn(state).when(groups).state(any());
        doReturn(state).when(groups).updateMembers(any(), any());
        doReturn(state).when(groups).deleteGroup(any(), any());
        mvc.perform(get("/api/v1/users/me/watchlist-groups").principal(token)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/users/me/watchlist-groups?x=1").principal(token)).andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/watchlist-groups/members").principal(token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[\"SH600030\"],\"group\":\"bank\",\"add\":\"yes\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/watchlist-groups/members").principal(token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ids\":[\"SH600030\"],\"group\":\"bank\",\"add\":true}"))
                .andExpect(status().isOk());
        verify(groups).updateMembers(any(), eq(new WatchlistGroups.MemberInput(List.of("SH600030"), "bank", true)));
        mvc.perform(post("/api/v1/users/me/watchlist-groups/delete").principal(token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"group\":\"bank\",\"extra\":1}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/watchlist-groups/delete").principal(token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"group\":\"bank\"}")).andExpect(status().isOk());

        doReturn(List.of(new WatchlistNotes.Note(UUID.randomUUID().toString(), "SH600030", "笔记", null,
                java.time.Instant.parse("2026-12-16T02:00:00Z")))).when(notes).list(any(), eq("SH600030"));
        mvc.perform(get("/api/v1/users/me/watchlist-notes/SH600030").principal(token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[0].body").value("笔记"));
        mvc.perform(get("/api/v1/users/me/watchlist-notes/SH600030?instrumentId=SH600030").principal(token))
                .andExpect(status().isBadRequest());
        String noteId = UUID.randomUUID().toString();
        doReturn(new WatchlistNotes.Note(noteId, "SH600030", "笔记", null, java.time.Instant.parse("2026-12-16T02:00:00Z")))
                .when(notes).add(any(), any());
        mvc.perform(post("/api/v1/users/me/watchlist-notes").principal(token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"noteId\":\"" + noteId + "\",\"instrumentId\":\"SH600030\",\"body\":\"笔记\",\"predictionId\":null}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.noteId").value(noteId));
        verify(notes).add(any(), eq(new WatchlistNotes.NoteInput(noteId, "SH600030", "笔记", null)));
        mvc.perform(post("/api/v1/users/me/watchlist-notes").principal(token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"noteId\":\"" + noteId + "\",\"instrumentId\":\"SH600030\",\"body\":\"笔记\",\"unknown\":1}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/v1/users/me/watchlist-notes").principal(token).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"noteId\":\"" + noteId + "\",\"instrumentId\":\"SH600030\",\"body\":7}"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/users/me/watchlist-notes/SH600030")).andExpect(status().isUnauthorized());
    }
}
