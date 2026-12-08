package com.aistock.prediction.verification;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class AkshareVerificationEvidence {
    static final String PROVIDER = "akshare-sina";
    static final String DEFINITION = "akshare-sina-backward-close-over-raw-v1";

    private AkshareVerificationEvidence() {}

    static JsonNode prepare(ObjectMapper mapper, VerificationRequest request, JsonNode input, JsonNode registered, JsonNode actual) {
        var stock = input.path("instrumentId").asText();
        var inputId = input.path("inputVersionId").asText();
        var original = registered.path("candidate");
        var originalWindow = window(original,stock);
        var actualWindow = window(actual,stock);
        if (!inputId.equals(registered.path("inputVersionId").asText())
                || !input.path("akshareCandidateVersionId").equals(original.path("versionId"))
                || !input.path("sourcePayloadHash").equals(original.path("sourcePayloadHash"))
                || !input.path("targetDates").equals(originalWindow.path("targetDates"))) throw VerificationValidator.invalid();

        var origin = LocalDate.parse(input.path("originDate").asText());
        var targets = input.path("targetDates");
        if (!targets.isArray() || targets.size()!=5 || !originalWindow.path("bars").isArray()
                || originalWindow.path("bars").isEmpty()) throw VerificationValidator.invalid();
        var oldOrigin = originalWindow.path("bars").get(originalWindow.path("bars").size()-1);
        var bars = byDate(actualWindow.path("bars"),true);
        var calendar = byDate(actualWindow.path("calendar"),false);
        if (!origin.toString().equals(oldOrigin.path("raw").path("date").asText())
                || !input.path("originRawClose").equals(oldOrigin.path("raw").path("close"))
                || !oldOrigin.equals(bars.get(origin.toString()))) throw VerificationValidator.invalid();

        String actualId = actual.path("versionId").asText();
        var identifier = UUID.nameUUIDFromBytes((inputId+"|"+actualId+"|"+request.dueThrough()).getBytes(StandardCharsets.UTF_8));
        var evidence = mapper.createObjectNode().put("realizationVersionId",identifier.toString())
                .put("instrumentId",stock).put("provider",PROVIDER).put("definition",DEFINITION)
                .put("akshareInputVersionId",inputId).put("akshareActualCandidateVersionId",actualId)
                .put("akshareInputSourceHash",original.path("sourcePayloadHash").asText())
                .put("sourcePayloadHash",actual.path("sourcePayloadHash").asText())
                .put("originDate",origin.toString()).put("dueThrough",request.dueThrough().toString())
                .put("capturedAt",actualWindow.path("fetchedAt").asText())
                .put("originRawClose",oldOrigin.path("raw").path("close").asText())
                .put("originBackwardClose",oldOrigin.path("backwardClose").asText());
        evidence.set("targetDates",targets);
        var calendarEvidence = evidence.putArray("calendar");
        var through = observationCutoff(targets,request.dueThrough());
        for (var date=origin; !date.isAfter(through); date=date.plusDays(1)) {
            var day=calendar.get(date.toString());
            if (day==null || !day.path("open").isBoolean()) throw VerificationValidator.invalid();
            calendarEvidence.addObject().put("date",date.toString()).put("open",day.path("open").booleanValue());
        }
        var observations = evidence.putArray("observations");
        for (var target : targets) {
            var date=LocalDate.parse(target.asText());
            if (date.isAfter(request.dueThrough())) continue;
            var point=observations.addObject().put("date",date.toString());
            var bar=bars.get(date.toString());
            if (!calendar.get(date.toString()).path("open").booleanValue()) {
                point.put("state","CALENDAR_CHANGED").putNull("rawClose").putNull("backwardClose");
            } else if (bar==null) {
                point.put("state","MISSING").putNull("rawClose").putNull("backwardClose");
            } else {
                point.put("state","VERIFIED").put("rawClose",bar.path("raw").path("close").asText())
                        .put("backwardClose",bar.path("backwardClose").asText());
            }
        }
        evidence.put("calendarHash",VerificationEvidence.hash(mapper,calendarEvidence));
        evidence.put("contentHash",contentHash(mapper,evidence));
        return evidence;
    }

    static LocalDate observationCutoff(JsonNode targets, LocalDate through) {
        if (!targets.isArray() || targets.size()!=5) throw VerificationValidator.invalid();
        try {
            var last=LocalDate.parse(targets.get(4).asText());
            return through.isAfter(last)?last:through;
        } catch (java.time.DateTimeException invalid) {
            throw VerificationValidator.invalid();
        }
    }

    static String contentHash(ObjectMapper mapper, JsonNode evidence) {
        var fields = List.of("realizationVersionId","instrumentId","provider","definition","originDate","targetDates",
                "dueThrough","akshareInputVersionId","akshareActualCandidateVersionId","akshareInputSourceHash",
                "sourcePayloadHash","calendarHash","originRawClose","originBackwardClose","observations");
        return VerificationEvidence.hash(mapper,fields.stream().map(evidence::path).toList());
    }

    private static JsonNode window(JsonNode reference, String stock) {
        var payload = reference.path("window");
        if (!stock.equals(reference.path("instrumentId").asText()) || !stock.equals(payload.path("instrumentId").asText())
                || !PROVIDER.equals(payload.path("provider").asText()) || !DEFINITION.equals(payload.path("definition").asText())
                || !"RAW".equals(payload.path("priceBasis").asText())
                || !reference.path("sourcePayloadHash").equals(payload.path("sourcePayloadHash"))) throw VerificationValidator.invalid();
        return payload;
    }

    private static Map<String,JsonNode> byDate(JsonNode rows, boolean bars) {
        if (!rows.isArray() || rows.size()>211) throw VerificationValidator.invalid();
        var result = new HashMap<String,JsonNode>();
        for (var row : rows) {
            var date = (bars ? row.path("raw") : row).path("date").asText();
            if (result.putIfAbsent(date,row)!=null) throw VerificationValidator.invalid();
        }
        return result;
    }
}
