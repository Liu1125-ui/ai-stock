package com.aistock.user.portfolio;

import com.aistock.common.BusinessException;
import com.aistock.user.watchlist.MarketCalendarClient;
import com.aistock.user.watchlist.RawDailyClient;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import feign.FeignException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static com.aistock.user.portfolio.PortfolioAnalyticsRecords.*;
import static com.aistock.user.portfolio.PortfolioLedgerRecords.DerivedState;

/** 真实组合每日估值（21）：读取 RAW 收盘价按日保存，缺价标注不完整且不填零/不沿用前值。 */
@Service
public class PortfolioValuationService {
    private static final String SELECT="SELECT valuation_date,state,cash_fen,market_value_fen,equity_fen,positions_json,missing_json,computed_at FROM portfolio_valuation WHERE user_id=?";
    private final JdbcTemplate db;
    private final TransactionTemplate write;
    private final ObjectMapper json;
    private final Clock clock;
    private final PortfolioLedgerService ledger;
    private final RawDailyClient raw;
    private final MarketCalendarClient calendar;
    private final String token;

    @Autowired
    public PortfolioValuationService(JdbcTemplate db,PlatformTransactionManager manager,ObjectMapper json,Clock clock,
                                     PortfolioLedgerService ledger,RawDailyClient raw,MarketCalendarClient calendar,
                                     @Value("${aistock.internal.token:}")String token){
        this.db=db;this.json=json;this.clock=clock;this.ledger=ledger;this.raw=raw;this.calendar=calendar;this.token=token;
        this.write=new TransactionTemplate(manager);
    }

    public ValuationList valuations(UUID owner){
        if(!ledger.active(owner))return new ValuationList(List.of());
        return new ValuationList(rows(owner));
    }

    public List<Valuation> rows(UUID owner){
        return db.query(SELECT+" ORDER BY valuation_date",(rs,n)->{
            LocalDate date=rs.getObject("valuation_date",LocalDate.class);
            String state=rs.getString("state");
            long cash=rs.getLong("cash_fen");
            Number market=(Number)rs.getObject("market_value_fen");
            Number equity=(Number)rs.getObject("equity_fen");
            List<ValuationPosition> positions=parse(rs.getString("positions_json"),new TypeReference<List<ValuationPosition>>(){});
            List<MissingQuote> missing=parse(rs.getString("missing_json"),new TypeReference<List<MissingQuote>>(){});
            LocalDateTime computed=rs.getObject("computed_at",LocalDateTime.class);
            return new Valuation(date.toString(),state,cash,market==null?null:market.longValue(),equity==null?null:equity.longValue(),
                    positions,missing,computed.toInstant(ZoneOffset.UTC));
        },owner.toString());
    }

    public ValuationResult save(UUID owner,LocalDate requested){
        if(!ledger.active(owner))throw error("PORTFOLIO_LEDGER_NOT_OPEN","请先启用组合账本",409);
        var data=ledger.data(owner);
        LocalDate date=resolveDate(requested,data.startDate());
        DerivedState derived=ledger.derivedAt(data,date);
        var priced=price(derived,date);
        Instant computedAt=clock.instant();
        Valuation candidate=new Valuation(date.toString(),priced.missing.isEmpty()?"COMPLETE":"INCOMPLETE",derived.cashFen(),
                priced.missing.isEmpty()?priced.marketValueFen:null,priced.missing.isEmpty()?Math.addExact(derived.cashFen(),priced.marketValueFen):null,
                priced.positions,priced.missing,computedAt);
        return write.execute(status->{
            db.queryForList("SELECT user_id FROM user_account WHERE user_id=? FOR UPDATE",owner.toString());
            var current=ledger.data(owner);
            if(current==null)throw error("PORTFOLIO_LEDGER_NOT_OPEN","请先启用组合账本",409);
            if(!derived.equals(ledger.derivedAt(current,date)))throw error("PORTFOLIO_LEDGER_CHANGED","账本流水已变化，请重新生成该日估值",409);
            Valuation existing=find(owner,date);
            if(existing!=null&&sameContent(existing,candidate))return new ValuationResult(existing,true);
            String positionsJson=writeJson(candidate.positions()),missingJson=writeJson(candidate.missing());
            LocalDateTime computed=PortfolioSupport.utcLocal(candidate.computedAt());
            if(existing==null){
                db.update("INSERT INTO portfolio_valuation(user_id,valuation_date,state,cash_fen,market_value_fen,equity_fen,positions_json,missing_json,computed_at) VALUES (?,?,?,?,?,?,?,?,?)",
                        owner.toString(),java.sql.Date.valueOf(date),candidate.state(),candidate.cashFen(),candidate.marketValueFen(),candidate.equityFen(),positionsJson,missingJson,computed);
            }else{
                db.update("UPDATE portfolio_valuation SET state=?,cash_fen=?,market_value_fen=?,equity_fen=?,positions_json=?,missing_json=?,computed_at=? WHERE user_id=? AND valuation_date=?",
                        candidate.state(),candidate.cashFen(),candidate.marketValueFen(),candidate.equityFen(),positionsJson,missingJson,computed,owner.toString(),java.sql.Date.valueOf(date));
            }
            return new ValuationResult(candidate,false);
        });
    }

    private record Priced(List<ValuationPosition> positions,List<MissingQuote> missing,long marketValueFen) {}

    private Priced price(DerivedState derived,LocalDate date){
        List<ValuationPosition> positions=new ArrayList<>();
        List<MissingQuote> missing=new ArrayList<>();
        long market=0;
        for(var holding:derived.positions()){
            Quote quoted=quote(holding.instrumentId(),date);
            if(quoted.priceFen()==null){
                missing.add(new MissingQuote(holding.instrumentId(),quoted.reason()));
                positions.add(new ValuationPosition(holding.instrumentId(),holding.quantity(),null,null));
                continue;
            }
            long value;
            try{value=Math.multiplyExact(holding.quantity(),quoted.priceFen());}catch(ArithmeticException error){missing.add(new MissingQuote(holding.instrumentId(),"INVALID"));positions.add(new ValuationPosition(holding.instrumentId(),holding.quantity(),null,null));continue;}
            market=Math.addExact(market,value);
            positions.add(new ValuationPosition(holding.instrumentId(),holding.quantity(),quoted.priceFen(),value));
        }
        positions.sort(Comparator.comparing(ValuationPosition::instrumentId));
        missing.sort(Comparator.comparing(MissingQuote::instrumentId));
        return new Priced(List.copyOf(positions),List.copyOf(missing),market);
    }

    private record Quote(Long priceFen,String reason) {}

    /** 单只股票在估值日的 RAW 正常收盘价（分）；缺失返回 null 并给出原因。 */
    private Quote quote(String instrumentId,LocalDate date){
        if(token==null||token.isBlank())return new Quote(null,"UNAVAILABLE");
        try{
            var reply=raw.rawDaily(instrumentId,date.toString(),date.toString(),token);
            if(reply==null||!"OK".equals(reply.code())||reply.data()==null)return new Quote(null,"UNAVAILABLE");
            var data=reply.data();
            if(data.bars()==null||data.bars().isEmpty())return new Quote(null,"NO_DATA");
            var bar=data.bars().stream().filter(b->b!=null&&date.toString().equals(b.date())).findFirst().orElse(null);
            if(bar==null)return new Quote(null,"NO_DATA");
            if(bar.tradeStatus()!=1)return new Quote(null,"SUSPENDED");
            Long fen=PortfolioSupport.priceFen(bar.close());
            if(fen==null)return new Quote(null,"INVALID");
            return new Quote(fen,null);
        }catch(FeignException error){return new Quote(null,"UNAVAILABLE");}
        catch(RuntimeException error){return new Quote(null,"UNAVAILABLE");}
    }

    /** 解析并校验估值日；requested 为空时取行情日历上 ≤ cutoff 的最近开市日。 */
    public LocalDate resolveDate(LocalDate requested,LocalDate startDate){
        LocalDate cutoff=PortfolioSupport.cutoff(clock);
        if(requested!=null){
            if(requested.isBefore(LocalDate.of(1990,1,1))||requested.isBefore(startDate)||requested.isAfter(cutoff))
                throw dateInvalid("估值日期须不早于账本启用日期且不晚于最近可估值日");
            var snapshot=loadCalendar(requested,requested);
            boolean open=snapshot.candidate().days().stream().anyMatch(d->d!=null&&requested.toString().equals(d.date())&&Boolean.TRUE.equals(d.open()));
            if(!open)throw dateInvalid("所选日期不是沪深交易日");
            return requested;
        }
        var snapshot=loadCalendar(cutoff.minusDays(20),cutoff);
        LocalDate latest=snapshot.candidate().days().stream()
                .filter(d->d!=null&&d.date()!=null&&Boolean.TRUE.equals(d.open()))
                .map(d->{try{return LocalDate.parse(d.date());}catch(RuntimeException error){return null;}})
                .filter(d->d!=null&&!d.isAfter(cutoff)).max(Comparator.naturalOrder()).orElse(null);
        if(latest==null)throw dateInvalid("交易日历中未找到可用交易日");
        if(latest.isBefore(startDate))throw dateInvalid("账本启用日期晚于最近交易日，暂无可估值日期");
        return latest;
    }

    private MarketCalendarClient.Snapshot loadCalendar(LocalDate start,LocalDate end){
        if(token==null||token.isBlank())throw calendarUnavailable();
        try{
            var reply=calendar.calendar(start.toString(),end.toString(),token);
            if(reply==null||!"OK".equals(reply.code())||reply.data()==null||reply.data().candidate()==null||reply.data().candidate().days()==null)
                throw calendarUnavailable();
            return reply.data();
        }catch(BusinessException error){throw error;}
        catch(FeignException error){throw calendarUnavailable();}
        catch(RuntimeException error){throw calendarUnavailable();}
    }

    private Valuation find(UUID owner,LocalDate date){
        List<Valuation> rows=db.query(SELECT+" AND valuation_date=?",(rs,n)->{
            List<ValuationPosition> positions=parse(rs.getString("positions_json"),new TypeReference<List<ValuationPosition>>(){});
            List<MissingQuote> missing=parse(rs.getString("missing_json"),new TypeReference<List<MissingQuote>>(){});
            Number market=(Number)rs.getObject("market_value_fen");
            Number equity=(Number)rs.getObject("equity_fen");
            LocalDateTime computed=rs.getObject("computed_at",LocalDateTime.class);
            return new Valuation(date.toString(),rs.getString("state"),rs.getLong("cash_fen"),market==null?null:market.longValue(),
                    equity==null?null:equity.longValue(),positions,missing,computed.toInstant(ZoneOffset.UTC));
        },owner.toString(),java.sql.Date.valueOf(date));
        return rows.isEmpty()?null:rows.get(0);
    }

    private boolean sameContent(Valuation existing,Valuation candidate){
        if(!existing.state().equals(candidate.state())||existing.cashFen()!=candidate.cashFen())return false;
        if(!java.util.Objects.equals(existing.marketValueFen(),candidate.marketValueFen()))return false;
        if(!java.util.Objects.equals(existing.equityFen(),candidate.equityFen()))return false;
        JsonNode storedPositions=json.valueToTree(existing.positions()),freshPositions=json.valueToTree(candidate.positions());
        JsonNode storedMissing=json.valueToTree(existing.missing()),freshMissing=json.valueToTree(candidate.missing());
        return storedPositions.equals(freshPositions)&&storedMissing.equals(freshMissing);
    }

    private <T> T parse(String raw,TypeReference<T> type){
        try{return json.readValue(raw,type);}
        catch(java.io.IOException error){throw new IllegalStateException("Invalid stored portfolio valuation JSON",error);}
    }
    private String writeJson(Object value){
        try{return json.writeValueAsString(value);}
        catch(java.io.IOException error){throw new IllegalStateException("Portfolio valuation serialization failed",error);}
    }
    private static BusinessException error(String code,String message,int status){return new BusinessException(code,message,HttpStatus.valueOf(status));}
    private static BusinessException dateInvalid(String message){return error("PORTFOLIO_VALUATION_DATE_INVALID",message,422);}
    private static BusinessException calendarUnavailable(){return error("MARKET_CALENDAR_UNAVAILABLE","交易日历暂不可用，无法确定或校验估值日",503);}
}
