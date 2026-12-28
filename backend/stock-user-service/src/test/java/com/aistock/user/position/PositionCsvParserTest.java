package com.aistock.user.position;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PositionCsvParserTest {
    @Test void parsesBomQuotesCrlfBlankLinesAndKeepsSourceLineNumbers(){
        var parsed=PositionCsvParser.parse("\uFEFFinstrumentId,quantity,averageCost\r\n\r\n\"SH600030\",\"100\",\"25.86\"\r\n\r\nSZ000002,5,10\r\n");
        assertTrue(parsed.errors().isEmpty());
        assertEquals(2,parsed.rows().size());
        assertEquals(3,parsed.rows().get(0).line());
        assertEquals(List.of("SH600030","100","25.86"),parsed.rows().get(0).fields());
        assertEquals(5,parsed.rows().get(1).line());
        assertEquals(List.of("SZ000002","5","10"),parsed.rows().get(1).fields());
    }

    @Test void rejectsEmptyWrongHeaderHeaderOnlyAndUnclosedQuotes(){
        assertTrue(PositionCsvParser.parse(" \r\n ").errors().get(0).contains("CSV 内容为空"));
        assertTrue(PositionCsvParser.parse("instrumentId,quantity,cost\nSH600030,1,20").errors().get(0).contains("表头"));
        assertTrue(PositionCsvParser.parse("instrumentId,quantity,averageCost\n").errors().get(0).contains("至少需要一行"));
        var unclosed=PositionCsvParser.parse("instrumentId,quantity,averageCost\nSH600030,100,\"25.86");
        assertTrue(unclosed.rows().isEmpty());
        assertTrue(unclosed.errors().get(0).contains("引号未闭合"));
        assertTrue(unclosed.errors().get(0).contains("第 2 行"));
    }

    @Test void rejectsQuotesAppearingAfterContentAndLeavesColumnCountToValidation(){
        var bad=PositionCsvParser.parse("instrumentId,quantity,averageCost\nSH600030,100,25.86\"");
        assertTrue(bad.errors().get(0).contains("引号格式不正确"));
        var shortRow=PositionCsvParser.parse("instrumentId,quantity,averageCost\nSH600030,100");
        assertEquals(1,shortRow.rows().size());
        assertEquals(2,shortRow.rows().get(0).fields().size());
    }
}
