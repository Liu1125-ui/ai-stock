package com.aistock.prediction.modelcatalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PublishedModelCardTest {
    private static final ObjectMapper MAPPER=new ObjectMapper();
    private static final Instant NOW=Instant.parse("2026-10-05T06:05:09.290921Z");

    @Test void legacyCardCarriesRegistrationDateButNeverInventoriesHoldout() throws Exception {
        var evaluation=new ModelRecords.Evaluation("b".repeat(64),"RETROSPECTIVE_DEVELOPMENT",43,2024,
                "0.032","0.0321","0.023","0.031","0.49");
        var manifest=MAPPER.readTree("""
                {"instruments":["SH600030"],"featureDefinition":"six","trainingCutoff":"2023-12-31"}
                """);
        var version=new ModelRecords.Version(UUID.randomUUID(),"transformer-s3-2023-seed43-fixture",
                "a".repeat(64),"c".repeat(64),"PUBLISHED",1,true,"e".repeat(64),manifest,evaluation,NOW);

        var card=ModelControllers.publishedCard(version,version.modelId());

        assertEquals("2026-10-05T06:05:09.290921Z",card.get("createdAt"));
        assertEquals(evaluation,card.get("evaluation"));
        assertEquals(Boolean.TRUE,card.get("recommended"));
        assertFalse(card.containsKey("holdout"));
        assertFalse(card.containsKey("manifest"));
    }

    @Test void rollingCardProjectsOnlySafeHoldoutDates() throws Exception {
        var rolling=new ModelRecords.RollingEvaluation("d".repeat(64),"0.023","0.022","0.49",593);
        var evaluation=new ModelRecords.Evaluation("b".repeat(64),"ROLLING_OUT_OF_SAMPLE",42,null,
                "0.02","0.021",null,null,null,rolling);
        var manifest=MAPPER.readTree("""
                {"instruments":["SH600030"],"featureDefinition":"six","trainingCutoff":"2024-12-31",
                 "trainingData":{"holdout":{"from":"2025-07-01","through":"2026-09-24"}}}
                """);
        var version=new ModelRecords.Version(UUID.randomUUID(),"transformer-s3-rolling-20241231-seed42-fixture",
                "a".repeat(64),"c".repeat(64),"PUBLISHED",1,true,"e".repeat(64),manifest,evaluation,NOW);

        var card=ModelControllers.publishedCard(version,UUID.randomUUID());

        assertEquals(Map.of("from","2025-07-01","through","2026-09-24"),card.get("holdout"));
        assertEquals(Boolean.FALSE,card.get("recommended"));
        assertEquals(evaluation,card.get("evaluation"));
        assertEquals(NOW.toString(),card.get("createdAt"));
    }
}
