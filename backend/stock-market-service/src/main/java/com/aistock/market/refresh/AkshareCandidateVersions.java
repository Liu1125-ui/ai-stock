package com.aistock.market.refresh;

import com.aistock.common.BusinessException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AkshareCandidateVersions {
    private static final String SELECT = """
            SELECT version_id, instrument_id, target_date, source_hash, candidate_json
            FROM akshare_watchlist_candidate WHERE instrument_id = ?
            """;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public AkshareCandidateVersions(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    public record CandidateVersion(String versionId, String instrumentId, String targetDate,
                                   String sourcePayloadHash, JsonNode window) {}

    public record InputVersion(String inputVersionId, CandidateVersion candidate) {}
    private record InputReference(String inputId, String candidateId, String hash) {}
    private static final String INPUT_SELECT = """
            SELECT input.input_version_id, input.candidate_version_id, input.source_payload_hash
            FROM akshare_forecast_input input
            JOIN akshare_watchlist_candidate candidate ON candidate.version_id = input.candidate_version_id
            WHERE candidate.instrument_id = ?
            """;

    public InputVersion publishInput(String instrumentId, String candidateId, String sourceHash, LocalDate cutoff) {
        var candidate = findById(instrumentId, candidateId);
        verifyPayload(candidate, sourceHash);
        var existing = inputReference(" AND input.candidate_version_id = ?", instrumentId, candidateId);
        if (existing != null) return resolve(existing, candidate);

        if (!candidateId.equals(findCurrent(instrumentId, cutoff).versionId())) {
            throw notCurrent();
        }
        jdbc.update("""
                INSERT INTO akshare_forecast_input(input_version_id, candidate_version_id, source_payload_hash)
                VALUES (?, ?, ?) ON DUPLICATE KEY UPDATE candidate_version_id = candidate_version_id
                """, UUID.randomUUID().toString(), candidateId, sourceHash);
        var saved = inputReference(" AND input.candidate_version_id = ?", instrumentId, candidateId);
        if (saved == null) throw invalidEvidence();
        return resolve(saved, candidate);
    }

    public InputVersion findInput(String instrumentId, String inputId) {
        validateInstrument(instrumentId);
        validateVersion(inputId);
        var input = inputReference(" AND input.input_version_id = ?", instrumentId, inputId);
        if (input == null) {
            throw new BusinessException("AKSHARE_FORECAST_INPUT_NOT_FOUND", "未找到 AKShare 预测输入版本", HttpStatus.NOT_FOUND);
        }
        var candidate = findById(instrumentId, input.candidateId());
        verifyPayload(candidate, input.hash());
        return resolve(input, candidate);
    }

    private InputReference inputReference(String clause, String instrumentId, String selector) {
        return jdbc.query(INPUT_SELECT + clause,
                (row, index) -> new InputReference(row.getString(1), row.getString(2), row.getString(3)),
                instrumentId, selector).stream().findFirst().orElse(null);
    }

    private InputVersion resolve(InputReference input, CandidateVersion candidate) {
        if (!input.hash().equals(candidate.sourcePayloadHash())) throw invalidEvidence();
        return new InputVersion(input.inputId(), candidate);
    }

    void verifyPayload(CandidateVersion candidate, String expectedHash) {
        var window = candidate.window();
        if (!candidate.sourcePayloadHash().equals(expectedHash)
                || !AkshareWatchlistPreparation.PROVIDER.equals(window.path("provider").asText())
                || !AkshareWatchlistPreparation.DEFINITION.equals(window.path("definition").asText())
                || !"RAW".equals(window.path("priceBasis").asText())) throw invalidEvidence();
        var payload = new TreeMap<String,Object>();
        for (var field : List.of("instrumentId", "provider", "definition", "priceBasis", "bars", "calendar", "targetDates")) {
            if (!window.hasNonNull(field)) throw invalidEvidence();
            payload.put(field, mapper.convertValue(window.get(field), Object.class));
        }
        try {
            // The producer hashes sorted JSON keys and excludes capture metadata.
            var bytes = mapper.writer().with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                    .without(SerializationFeature.INDENT_OUTPUT).writeValueAsBytes(payload);
            var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            if (!digest.equals(expectedHash)) throw invalidEvidence();
        } catch (JsonProcessingException invalid) {
            throw invalidEvidence();
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 unavailable", unavailable);
        }
    }

    public CandidateVersion actualWindow(String instrumentId, LocalDate through) {
        var candidate = findCurrent(instrumentId,through);
        verifyPayload(candidate,candidate.sourcePayloadHash());
        return candidate;
    }

    public CandidateVersion findByTarget(String instrumentId, String targetDate) {
        validateInstrument(instrumentId);
        if (targetDate == null || !targetDate.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) {
            throw invalidReference();
        }
        try {
            return find(SELECT + " AND target_date = ?", instrumentId, LocalDate.parse(targetDate));
        } catch (DateTimeParseException invalid) {
            throw invalidReference();
        }
    }

    public CandidateVersion findCurrent(String instrumentId, LocalDate cutoff) {
        validateInstrument(instrumentId);
        var version = find(SELECT + " AND target_date <= ? ORDER BY target_date DESC LIMIT 1", instrumentId, cutoff);
        var calendar = version.window().path("calendar");
        var bars = version.window().path("bars");
        if (!calendar.isArray() || calendar.isEmpty() || !bars.isArray() || bars.size() != 60) {
            throw invalidEvidence();
        }
        try {
            var first = LocalDate.parse(calendar.get(0).path("date").asText());
            var last = LocalDate.parse(calendar.get(calendar.size() - 1).path("date").asText());
            var origin = LocalDate.parse(bars.get(59).path("raw").path("date").asText());
            LocalDate expected = null;
            if (!cutoff.isBefore(first) && !cutoff.isAfter(last)) {
                for (var day : calendar) {
                    var date = LocalDate.parse(day.path("date").asText());
                    if (day.path("open").asBoolean() && !date.isAfter(cutoff)) expected = date;
                }
            }
            if (!origin.equals(expected)) {
                throw notCurrent();
            }
            return version;
        } catch (DateTimeParseException invalid) {
            throw invalidEvidence();
        }
    }

    public CandidateVersion findById(String instrumentId, String versionId) {
        validateInstrument(instrumentId);
        validateVersion(versionId);
        return find(SELECT + " AND version_id = ?", instrumentId, versionId);
    }

    private static void validateVersion(String versionId) {
        if (versionId == null || !versionId.matches("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}")) {
            throw invalidReference();
        }
    }

    private CandidateVersion find(String sql, String instrumentId, Object selector) {
        return jdbc.query(sql, (row, index) -> {
            var hash = row.getString("source_hash");
            try {
                var window = mapper.readTree(row.getString("candidate_json"));
                if (window == null || !window.isObject() || !hash.equals(window.path("sourcePayloadHash").asText())
                        || !instrumentId.equals(window.path("instrumentId").asText())) {
                    throw invalidEvidence();
                }
                return new CandidateVersion(row.getString("version_id"), instrumentId,
                        row.getDate("target_date").toLocalDate().toString(), hash, window);
            } catch (JsonProcessingException invalid) {
                throw invalidEvidence();
            }
        }, instrumentId, selector).stream().findFirst().orElseThrow(() ->
                new BusinessException("AKSHARE_CANDIDATE_NOT_FOUND", "未找到对应的 AKShare 候选版本", HttpStatus.NOT_FOUND));
    }

    private static void validateInstrument(String instrumentId) {
        if (instrumentId == null || !instrumentId.matches("(SH|SZ)[0-9]{6}")) {
            throw invalidReference();
        }
    }

    private static BusinessException notCurrent() {
        return new BusinessException("AKSHARE_CANDIDATE_NOT_CURRENT", "AKShare 候选尚未覆盖当前交易日", HttpStatus.CONFLICT);
    }

    private static BusinessException invalidReference() {
        return new BusinessException("AKSHARE_CANDIDATE_REFERENCE_INVALID", "AKShare 候选版本引用不正确", HttpStatus.BAD_REQUEST);
    }

    private static BusinessException invalidEvidence() {
        return new BusinessException("AKSHARE_CANDIDATE_EVIDENCE_INVALID", "AKShare 候选版本证据不可用", HttpStatus.CONFLICT);
    }
}
