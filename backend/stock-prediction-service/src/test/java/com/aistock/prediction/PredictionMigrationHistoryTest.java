package com.aistock.prediction;

import org.junit.jupiter.api.Test;
import java.nio.file.*;
import java.util.*;
import java.util.zip.CRC32;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

class PredictionMigrationHistoryTest {
    // Released migrations are immutable. Extend this baseline only after a verified rollout.
    private static final List<String> RELEASED = List.of(
        "V1__model_catalog.sql -746086025",
        "V2__ordered_model_audit.sql 1957021390",
        "V3__forecast_requests.sql -1702243104",
        "V4__forecast_verification.sql -377240413",
        "V5__prediction_explanations.sql -93160296",
        "V6__stock_analysis.sql 240596427",
        "V7__stock_questions.sql 506435421",
        "V8__stock_comparisons.sql 1589164668",
        "V9__comparison_explanations.sql -1917619890",
        "V10__portfolio_analyses.sql -1765865442",
        "V11__portfolio_questions.sql -920440590",
        "V12__analysis_execution_admission.sql 1141322790",
        "V13__analysis_market_use.sql -579287003",
        "V14__forecast_verification_market_use.sql -719985009",
        "V15__comparison_market_use.sql -1465254009",
        "V16__portfolio_market_use.sql -72379434",
        "V17__training_admission.sql 59979395",
        "V18__training_dispatch.sql 1471714549",
        "V19__weekly_training_plan.sql 107673398",
        "V20__weekly_training_admission.sql 434073853",
        "V21__hk_forecast_input_binding.sql 1913431124",
        "V22__hk_prediction_verification.sql 2039934005",
        "V23__quick_comparison.sql -1512817441",
        "V24__prediction_notice_outbox.sql 343666328",
        "V25__forecast_akshare_input_reference.sql -50009870"
    );

    @Test void releasedMigrationsMatchSourceAndBuildOutput() throws Exception {
        check(Path.of("src/main/resources/db/migration"));
        // `-Pcli-build` 将编译输出放到 target/maven-classes；普通构建为 target/classes。
        // 干净检出用 cli-build 时不能假设 target/classes 一定存在。
        var buildOutput = Path.of("target/classes/db/migration");
        if (!Files.isDirectory(buildOutput)) buildOutput = Path.of("target/maven-classes/db/migration");
        check(buildOutput);
    }

    private static void check(Path folder) throws Exception {
        var versions = new TreeMap<Integer,Path>();
        try (var stream = Files.list(folder)) {
            for (Path file : stream.filter(p -> p.toString().endsWith(".sql")).toList()) {
                var name = file.getFileName().toString();
                if (!name.startsWith("V")) continue;
                assertTrue(name.matches("V[1-9][0-9]*__.+[.]sql"), name);
                int version = Integer.parseInt(name.substring(1, name.indexOf("__")));
                assertNull(versions.put(version,file), "Duplicate migration " + file);
            }
        }
        int version = 1;
        for (String expected : RELEASED) {
            var file = versions.get(version++);
            assertNotNull(file, expected);
            var checksum = new CRC32();
            for (var line : Files.readAllLines(file, UTF_8)) checksum.update(line.getBytes(UTF_8));
            assertEquals(expected, file.getFileName() + " " + (int)checksum.getValue(), folder.toString());
        }
    }
}
