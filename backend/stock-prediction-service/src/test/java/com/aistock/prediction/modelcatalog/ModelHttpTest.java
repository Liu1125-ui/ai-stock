package com.aistock.prediction.modelcatalog;
import com.aistock.common.*;
import com.aistock.prediction.security.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.*;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.mock.web.MockCookie;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
@Tag("mysql") @WebAppConfiguration @SpringJUnitConfig(ModelHttpTest.Config.class)
class ModelHttpTest {
    static final String SERVICE="private-model-test";
    @Configuration @EnableWebSecurity @org.springframework.web.servlet.config.annotation.EnableWebMvc
    @Import({PredictionSecurityConfiguration.class,ModelControllers.class,ApiExceptionHandler.class})
    static class Config {
        @Bean ModelDatabaseFixture db(){return new ModelDatabaseFixture();}
        @Bean ModelRepository repo(ModelDatabaseFixture db,ObjectMapper mapper){return new ModelRepository(db.jdbc,mapper);}
        @Bean ArtifactInspector inspector(){return ModelCatalogMysqlTest::inspect;}
        @Bean ModelCatalogService catalog(ModelRepository r,ArtifactInspector i,ObjectMapper m){return new ModelCatalogService(r,i,ModelCatalogMysqlTest.NOW,m);}
        @Bean ModelReleaseService release(ModelRepository r,ArtifactInspector i,ObjectMapper m){return new ModelReleaseService(r,i,ModelCatalogMysqlTest.NOW,m);}
        @Bean SessionIdentityClient identity(){return (input,token)->ApiResponse.success(new SessionIdentityClient.Identity(UUID.nameUUIDFromBytes(input.token().getBytes()),input.token().equals("admin-session")?"ADMIN":"USER",false,0),"test");}
        @Bean static org.springframework.context.support.PropertySourcesPlaceholderConfigurer properties(){var p=new org.springframework.context.support.PropertySourcesPlaceholderConfigurer();var props=new java.util.Properties();props.setProperty("aistock.internal.token",SERVICE);p.setProperties(props);return p;}
    }
    @Autowired WebApplicationContext context;@Autowired ModelCatalogService catalog;@Autowired ObjectMapper mapper;
    @BeforeEach void cleanIsolatedModels(){new ModelDatabaseFixture();}
    private MockMvc mvc(){return MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();}
    private MockCookie cookie(String token){return new MockCookie("AISTOCK_SESSION",token);}
    @Test void publicRequiresSessionAndForgedRoleCannotReadAdmin()throws Exception{
        mvc().perform(get("/api/v1/models").header("X-Service-Token",SERVICE).header("X-Role","ADMIN")).andExpect(status().isUnauthorized());
        mvc().perform(get("/api/v1/admin/models").cookie(cookie("user-session")).header("X-Role","ADMIN")).andExpect(status().isForbidden());
        mvc().perform(get("/api/v1/models").cookie(cookie("user-session"))).andExpect(status().isOk()).andExpect(jsonPath("$.data.items").isArray());
    }
    @Test void adminCanReadButOriginCsrfAndUnknownActorInputAreRejected()throws Exception{
        var v=catalog.register(ModelCatalogMysqlTest.candidate(42));var uri="/api/v1/admin/models/"+v.modelId()+"/publish";
        mvc().perform(get("/api/v1/admin/models").cookie(cookie("admin-session"))).andExpect(status().isOk()).andExpect(jsonPath("$.data.head.currentModelId").isEmpty());
        mvc().perform(post(uri).cookie(cookie("admin-session")).contentType("application/json").content("{}")).andExpect(status().isForbidden());
        mvc().perform(post(uri).cookie(cookie("admin-session")).header("Origin","http://127.0.0.1:15173").contentType("application/json").content("{}")).andExpect(status().isForbidden());
        var csrf=new MockCookie("XSRF-TOKEN","known-csrf");
        mvc().perform(post(uri).cookie(cookie("admin-session"),csrf).header("Origin","http://127.0.0.1:15173").header("X-XSRF-TOKEN",csrf.getValue()).contentType("application/json").content("{\"actorId\":\"forged\"}")).andExpect(status().isBadRequest());
        var action=new ModelRecords.ActionInput(UUID.randomUUID(),v.revision(),catalog.head().revision(),"已查看真实误差与基线并确认回顾性实验局限",true);
        mvc().perform(post(uri).cookie(cookie("admin-session"),csrf).header("Origin","http://127.0.0.1:15173").header("X-XSRF-TOKEN",csrf.getValue()).contentType("application/json").content(mapper.writeValueAsString(action))).andExpect(status().isOk()).andExpect(jsonPath("$.data.model.state").value("PUBLISHED"));
    }
    @Test void publicationRequiresServiceIdentityAndRejectsPendingOrMissing()throws Exception{
        var v=catalog.register(ModelCatalogMysqlTest.candidate(42));var uri="/internal/v1/models/"+v.modelId()+"/publication";
        mvc().perform(get(uri).cookie(cookie("admin-session"))).andExpect(status().isUnauthorized());
        mvc().perform(get(uri+";x").header("X-Service-Token",SERVICE)).andExpect(status().is4xxClientError());
        mvc().perform(get(uri).header("X-Service-Token",SERVICE)).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("MODEL_NOT_PUBLISHED"));
        mvc().perform(get("/internal/v1/models/"+UUID.randomUUID()+"/publication").header("X-Service-Token",SERVICE)).andExpect(status().isNotFound());
    }
    @Test void publicationDescriptorReflectsPublishedVersionAndRejectsOffline()throws Exception{
        var v=catalog.register(ModelCatalogMysqlTest.candidate(42));var repo=context.getBean(ModelRepository.class);var release=context.getBean(ModelReleaseService.class);
        var actor=new ModelRecords.Actor(UUID.randomUUID(),"ADMIN");
        var a=new ModelRecords.ActionInput(UUID.randomUUID(),v.revision(),repo.head().revision(),"已核对模型版本与回顾性局限用于隔离测试",true);
        var published=release.mutate(actor,v.modelId(),"publish",a);var uri="/internal/v1/models/"+v.modelId()+"/publication";
        mvc().perform(get(uri).header("X-Service-Token",SERVICE)).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.modelId").value(v.modelId().toString())).andExpect(jsonPath("$.data.artifactId").value(v.artifactId()))
            .andExpect(jsonPath("$.data.manifestHash").value(v.manifestHash())).andExpect(jsonPath("$.data.checkpointHash").value(v.checkpointHash()))
            .andExpect(jsonPath("$.data.publicationRevision").value(1));
        release.mutate(actor,v.modelId(),"offline",new ModelRecords.ActionInput(UUID.randomUUID(),published.model().revision(),repo.head().revision(),"已结束本机隔离契约测试并下线该版本",false));
        mvc().perform(get(uri).header("X-Service-Token",SERVICE)).andExpect(status().isConflict()).andExpect(jsonPath("$.data").isEmpty());
    }
    @Test void internalRegistrationAuthenticatesBeforeBodyAndBoundsSize()throws Exception{
        mvc().perform(post("/internal/v1/models/candidates").contentType("application/json").content("{")).andExpect(status().isUnauthorized());
        mvc().perform(post("/internal/v1/models/candidates;x").contentType("application/json").content("{")).andExpect(status().is4xxClientError());
        mvc().perform(post("/internal/v1/models/candidates").header("X-Service-Token",SERVICE).contentType("application/json").content("x".repeat(65537))).andExpect(status().isPayloadTooLarge());
    }
}
