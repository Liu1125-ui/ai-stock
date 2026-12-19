package com.aistock.prediction.modelcatalog;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;

public final class GeneralScope {
    static final String ID = "transformer-s3-pool-e8f6309d204bfa15";
    static final String HASH = "148e2551823e686e917761512dba6214e776cd6ecbd8fd5e3039f3960773a79a";
    static final Set<String> STOCKS = readUniverse();

    private static Set<String> readUniverse() {
        String expected = System.getenv("GENERAL_A_SHARE_SHA256");
        if (expected == null || expected.isBlank()) return Set.of();
        try {
            byte[] raw = Files.readAllBytes(Path.of("/app/general-universe.txt"));
            if (!expected.equals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw))))
                throw new IllegalStateException("general universe digest mismatch");
            var stocks = new TreeSet<String>();
            new String(raw, java.nio.charset.StandardCharsets.US_ASCII).lines().forEach(stock -> {
                if (!accept(ID, HASH, Set.of(stock), stock)) throw new IllegalArgumentException("invalid stock");
                stocks.add(stock);
            });
            return Collections.unmodifiableSet(stocks);
        } catch (Exception e) { throw new IllegalStateException("Invalid general universe", e); }
    }

    static boolean accept(String id, String hash, Set<String> stocks, String stock) {
        return ID.equals(id) && HASH.equals(hash) && stock != null && stocks.contains(stock)
            && stock.matches("(SH60|SH68|SZ00|SZ30)[0-9]{4}");
    }

    public static boolean includes(ModelRecords.Version model, String stock) {
        return "PUBLISHED".equals(model.state()) && accept(model.artifactId(),model.manifestHash(),STOCKS,stock);
    }
}