package com.aistock.user.portfolio;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** 真实组合账本（20）与估值（21）的接口/存储记录；金额均为整数分。 */
public final class PortfolioLedgerRecords {
    private PortfolioLedgerRecords() {}

    public static final int MAX_TX = 1000;
    public static final long MAX_QUANTITY = 1_000_000_000L;
    public static final long MAX_AMOUNT_FEN = 100_000_000_000L;
    public static final long MAX_PRICE_FEN = 100_000_000L;

    public record OpeningPosition(String instrumentId, long quantity, String averageCost) {}
    public record LedgerPosition(String instrumentId, long quantity, String averageCost) {}

    public record LedgerState(boolean active, String startDate, long revision, long cashFen,
                              List<LedgerPosition> openingPositions, List<LedgerPosition> positions,
                              int transactionCount, String openedAt) {}

    public record LedgerTransaction(long seq, String txId, String type, String instrumentId,
                                    String tradeDate, Long quantity, Long priceFen, long feeFen,
                                    long amountFen, String note, String createdAt) {}

    public record TransactionList(List<LedgerTransaction> items) {}

    public record OpenInput(String startDate) {}

    public record TransactionInput(String txId, String type, String instrumentId, String tradeDate,
                                   Long quantity, String price, String fee, String amount, String note) {}

    public record TransactionResult(LedgerTransaction transaction, LedgerState ledger) {}

    /** 数据库/内部流转用的规范记录。 */
    public record TxRow(long seq, String txId, String type, String instrumentId, LocalDate tradeDate,
                        Long quantity, Long priceFen, long feeFen, long amountFen, String note,
                        String payloadHash, Instant createdAt) {}

    public record LedgerData(LocalDate startDate, long revision, List<OpeningPosition> opening,
                             List<TxRow> rows, Instant openedAt, Instant updatedAt) {}

    public record DerivedState(long cashFen, List<LedgerPosition> positions) {}
}
