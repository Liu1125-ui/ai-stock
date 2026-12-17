package com.aistock.prediction.modelcatalog;

import com.aistock.prediction.modelcatalog.ModelRecords.ActionInput;
import com.aistock.prediction.modelcatalog.ModelRecords.Actor;
import com.aistock.prediction.modelcatalog.ModelRecords.ModelAudit;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

@Tag("mysql")
class ModelAuditMysqlTest {
    private ModelReleaseService release(ModelRepository repo){
        return new ModelReleaseService(repo,ModelCatalogMysqlTest::inspect,ModelCatalogMysqlTest.NOW,ModelCatalogMysqlTest.MAPPER);
    }

    @Test void auditCoversRegisterPublishRejectOfflineRecommendAndRollbackAndFiltersByOperationId(){
        var fixture=new ModelDatabaseFixture();
        var catalog=ModelCatalogMysqlTest.service(fixture);
        var repo=new ModelRepository(fixture.jdbc,ModelCatalogMysqlTest.MAPPER);
        var release=release(repo);
        var actor=new Actor(UUID.randomUUID(),"ADMIN");

        var v42=catalog.register(ModelCatalogMysqlTest.candidate(42));
        var publishOp=UUID.randomUUID();
        var published=release.mutate(actor,v42.modelId(),"publish",
                new ActionInput(publishOp,v42.revision(),repo.head().revision(),"发布理由-不应出现在模型审计投影文本中",true));
        var recommendInput=new ActionInput(UUID.randomUUID(),published.model().revision(),repo.head().revision(),"推荐理由-不应出现在模型审计投影文本中",true);
        var recommended=release.mutate(actor,v42.modelId(),"recommend",recommendInput);
        var offlineInput=new ActionInput(UUID.randomUUID(),recommended.model().revision(),repo.head().revision(),"下线理由-不应出现在模型审计投影文本中",true);
        var offline=release.mutate(actor,v42.modelId(),"offline",offlineInput);
        var rollbackInput=new ActionInput(UUID.randomUUID(),offline.model().revision(),repo.head().revision(),"回滚理由-不应出现在模型审计投影文本中",true);
        release.mutate(actor,v42.modelId(),"rollback",rollbackInput);
        var v43=catalog.register(ModelCatalogMysqlTest.candidate(43));
        var rejectOp=UUID.randomUUID();
        release.mutate(actor,v43.modelId(),"reject",
                new ActionInput(rejectOp,v43.revision(),repo.head().revision(),"拒绝理由-不应出现在模型审计投影文本中",true));

        var all=repo.audits(null,50);
        assertEquals(7,all.size());
        assertEquals(List.of("REJECT","REGISTER","ROLLBACK","OFFLINE","RECOMMEND","PUBLISH","REGISTER"),
                all.stream().map(ModelAudit::actionCode).toList());
        assertTrue(all.stream().allMatch(row->"MODEL".equals(row.source())));
        assertEquals(rejectOp,all.get(0).operationId());
        assertEquals(rejectOp.toString(),all.get(0).traceId());
        assertEquals(actor.userId(),all.get(0).actorId());
        assertEquals(v43.modelId(),all.get(0).modelId());
        assertNull(all.get(1).operationId());
        assertNull(all.get(1).traceId());
        assertNull(all.get(1).actorId());
        assertEquals("REGISTER",all.get(1).actionCode());
        assertNull(all.get(6).operationId());
        assertEquals("REGISTER",all.get(6).actionCode());
        assertNotNull(all.get(0).occurredAt());

        // Exact operation_id filter covers every existing decision event.
        var publishRows=repo.audits(publishOp.toString(),50);
        assertEquals(1,publishRows.size());
        assertEquals("PUBLISH",publishRows.get(0).actionCode());
        assertEquals(publishOp,publishRows.get(0).operationId());
        assertEquals(actor.userId(),publishRows.get(0).actorId());
        assertEquals(v42.modelId(),publishRows.get(0).modelId());
        assertEquals(all.get(5).eventId(),publishRows.get(0).eventId());
        var expected=Map.of("PUBLISH",publishOp,"RECOMMEND",recommendInput.operationId(),"OFFLINE",offlineInput.operationId(),
                "ROLLBACK",rollbackInput.operationId(),"REJECT",rejectOp);
        for(var entry:expected.entrySet()){
            var rows=repo.audits(entry.getValue().toString(),50);
            assertEquals(1,rows.size(),entry.getKey());
            assertEquals(entry.getKey(),rows.get(0).actionCode());
            assertEquals(entry.getValue(),rows.get(0).operationId());
        }
        assertTrue(repo.audits(UUID.randomUUID().toString(),50).isEmpty());
        assertTrue(repo.audits("not-an-operation",50).isEmpty());

        // Newest first; limit applies to the ordered rows.
        assertEquals(List.of("REJECT","REGISTER"),repo.audits(null,2).stream().map(ModelAudit::actionCode).toList());
        assertEquals(List.of("REJECT"),repo.audits(null,1).stream().map(ModelAudit::actionCode).toList());

        // The projection record can never carry reason text or raw result_json.
        assertEquals(List.of("eventId","operationId","modelId","actorId","actionCode","occurredAt","source","traceId"),
                Arrays.stream(ModelAudit.class.getRecordComponents()).map(java.lang.reflect.RecordComponent::getName).toList());
    }
}
