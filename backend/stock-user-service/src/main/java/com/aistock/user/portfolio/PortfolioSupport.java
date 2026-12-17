package com.aistock.user.portfolio;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

/** 组合估值/分析的共用口径：金额分、上海时区截止规则与四位小数百分比。 */
final class PortfolioSupport {
    static final ZoneId SHANGHAI=ZoneId.of("Asia/Shanghai");
    private PortfolioSupport(){}

    /** 与既有组合分析一致：上海时间 20:00 前仅取前一日，否则可取当日。 */
    static LocalDate cutoff(Clock clock){
        var local=clock.instant().atZone(SHANGHAI);
        return local.toLocalTime().isBefore(LocalTime.of(20,0))?local.toLocalDate().minusDays(1):local.toLocalDate();
    }

    /** RAW 收盘价字符串 → 分（HALF_UP）。非法、非正或超过上限返回 null。 */
    static Long priceFen(String close){
        if(close==null||close.isBlank())return null;
        try{
            BigDecimal value=new BigDecimal(close.strip());
            if(value.signum()<=0)return null;
            long fen=value.movePointRight(2).setScale(0,RoundingMode.HALF_UP).longValueExact();
            return fen>0&&fen<=PortfolioLedgerRecords.MAX_PRICE_FEN?fen:null;
        }catch(RuntimeException error){return null;}
    }

    static double round4(double value){return Math.round(value*10000.0)/10000.0;}

    /** 比率（0.1234）→ 百分比（12.34，4 位小数）。 */
    static double percent4(double ratio){return round4(ratio*100.0);}

    static java.time.LocalDateTime utcLocal(Instant instant){return java.time.LocalDateTime.ofInstant(instant,ZoneOffset.UTC);}
}
