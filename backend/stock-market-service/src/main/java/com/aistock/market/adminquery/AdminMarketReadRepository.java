package com.aistock.market.adminquery;

import static com.aistock.market.adminquery.AdminMarketRecords.*;
import com.aistock.common.BusinessException;
import com.aistock.common.adminmarket.AdminMarketQuery;
import com.aistock.common.adminmarket.AdminMarketQuery.*;
import java.sql.*;import java.time.*;import java.util.*;import java.util.function.Supplier;
import org.springframework.dao.DataAccessException;import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Repository;import org.springframework.transaction.*;import org.springframework.transaction.support.TransactionTemplate;

@Repository
public class AdminMarketReadRepository {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate read;
    private final CoverageDiagnostics diagnostics=new CoverageDiagnostics();
    private final VersionCursor cursors=new VersionCursor();
    private static final String MATCH="v.version_id is not null and v.instrument_id=i.instrument_id and binary v.provider=binary h.provider and binary v.price_basis=binary h.price_basis";
    private static final String STATE="case when h.version_id is null then 'NO_VERSION' when not ("+MATCH+") then 'REFERENCE_ERROR' else v.status end";
    private static final String CURRENT="exists(select 1 from instrument_data_head h where h.instrument_id=v.instrument_id and h.provider=v.provider and h.price_basis=v.price_basis and h.version_id=v.version_id)";
    private static final String VERSION_COLUMNS="v.version_id,v.provider,v.price_basis,v.status,v.quality,v.coverage_start,v.coverage_end,v.fetched_at,v.published_at,"+CURRENT+" current_ref";
    public AdminMarketReadRepository(JdbcTemplate jdbc) {
        this.jdbc=jdbc;read=new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
        read.setReadOnly(true);read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);read.setTimeout(5);
    }
    public HeadPage heads(ListFilter f,Instant now) {
        if(f.page()<1||f.page()>AdminMarketQuery.MAX_PAGE||f.size()<1||f.size()>AdminMarketQuery.MAX_SIZE)throw AdminMarketQuery.invalid();
        return query(()->{
            var sql=new StringBuilder("""
                select i.instrument_id,i.ticker,i.display_name,i.name_verified,i.listing_status,
                    coalesce(h.provider,xv.provider) provider,
                    case when h.provider is not null then h.price_basis when xv.version_id is not null then 'RAW' else null end price_basis,
                    coalesce(h.version_id,xv.version_id) head_id,
                    case when h.provider is not null then h.revision when xv.version_id is not null then 1 else null end revision,
                    coalesce(h.checked_at,eh.checked_at) checked_at,
                    coalesce(h.last_error_code,eh.last_error_code) last_error_code,
                    case when h.provider is not null then v.status when xv.version_id is not null then 'AVAILABLE' else null end status,
                    case when h.provider is not null then v.quality when xv.version_id is not null then 'VERIFIED' else null end quality,
                    case when h.provider is not null then v.coverage_start when xv.version_id is not null then xv.first_trade_date else null end coverage_start,
                    case when h.provider is not null then v.coverage_end when xv.version_id is not null then xv.last_trade_date else null end coverage_end,
                    case when h.provider is not null then v.fetched_at when xv.version_id is not null then xv.fetched_at else null end fetched_at,
                    case when h.provider is not null then v.published_at when xv.version_id is not null then xv.fetched_at else null end published_at,
                    case when h.provider is not null then (%s) when xv.version_id is not null then 1 else 0 end relation_ok,
                    case when h.version_id is not null then (case when not (%s) then 'REFERENCE_ERROR' else v.status end) when xv.version_id is not null then 'AVAILABLE' else 'NO_VERSION' end head_state
                from instrument i
                left join instrument_data_head h on h.instrument_id=i.instrument_id
                left join market_data_version v on v.version_id=h.version_id
                left join expanded_daily_head eh on eh.instrument_id=i.instrument_id and h.instrument_id is null and i.security_type in ('ETF','INDEX','HK_STOCK')
                left join expanded_daily_version xv on xv.version_id=eh.version_id and xv.instrument_id=i.instrument_id
                where i.demo_only=false
                """.formatted(MATCH, MATCH));
            var args=new ArrayList<Object>();
            if(f.provider()!=null){sql.append(" and lower(coalesce(h.provider,xv.provider))=?");args.add(f.provider());}
            if(f.q()!=null) {sql.append(" and (i.instrument_id like ? escape '!' or i.ticker like ? escape '!' or i.display_name like ? escape '!')");var term="%"+f.q().replace("!","!!").replace("%","!%").replace("_","!_")+"%";args.add(term);args.add(term);args.add(term);}
            if(f.headState()!=null){sql.append(" and (case when h.version_id is not null then (case when not (").append(MATCH).append(") then 'REFERENCE_ERROR' else v.status end) when xv.version_id is not null then 'AVAILABLE' else 'NO_VERSION' end)=?");args.add(f.headState());}
            sql.append(" order by i.instrument_id,coalesce(h.provider,xv.provider),h.price_basis limit ? offset ?");args.add(f.size()+1);args.add((f.page()-1)*f.size());
            var rows=jdbc.query(sql.toString(),(rs,n)->{
                boolean match=rs.getBoolean("relation_ok"),present=rs.getString("provider")!=null;
                return new HeadRow(rs.getString("instrument_id"),rs.getString("ticker"),rs.getString("display_name"),rs.getBoolean("name_verified"),rs.getString("listing_status"),rs.getString("provider"),rs.getString("price_basis"),present,rs.getString("head_state"),rs.getString("head_id"),present?Long.toString(rs.getLong("revision")):null,match?rs.getString("status"):null,match?rs.getString("quality"):null,match?date(rs,"coverage_start"):null,match?date(rs,"coverage_end"):null,instant(rs,"checked_at"),match?instant(rs,"fetched_at"):null,match?instant(rs,"published_at"):null,AdminMarketErrors.safe(rs.getString("last_error_code")));
            },args.toArray());
            return new HeadPage(now,DEFINITION,f,rows.stream().limit(f.size()).toList(),rows.size()>f.size());
        });
    }
    public VersionPage versions(String instrumentId,HistoryFilter f,Instant now) {
        if(f.size()<1||f.size()>AdminMarketQuery.MAX_SIZE)throw AdminMarketQuery.invalid();
        var cursor=f.cursor()==null?null:cursors.decode(f.cursor(),instrumentId,f.provider());
        return query(()->{
            requireInstrument(instrumentId);
            var sql=new StringBuilder("select "+VERSION_COLUMNS+" from market_data_version v where v.instrument_id=?");var args=new ArrayList<Object>();args.add(instrumentId);
            if(f.provider()!=null){sql.append(" and lower(v.provider)=?");args.add(f.provider());}
            if(cursor!=null){sql.append(" and (v.published_at<? or (v.published_at=? and v.version_id<?))");args.add(Timestamp.from(cursor.lastPublishedAt()));args.add(Timestamp.from(cursor.lastPublishedAt()));args.add(cursor.lastVersionId().toString());}
            sql.append(" order by v.published_at desc,v.version_id desc limit ?");args.add(f.size()+1);
            var rows=jdbc.query(sql.toString(),(rs,n)->version(rs),args.toArray());var items=rows.stream().limit(f.size()).toList();String next=null;
            if(rows.size()>f.size()){var last=items.get(items.size()-1);next=cursors.encode(new VersionCursor.Cursor(instrumentId,f.provider(),last.publishedAt(),UUID.fromString(last.versionId())));}
            var ingestionSql="select operation_id,state,version_id,error_code,created_at,finished_at from market_ingestion_operation where instrument_id=?"+(f.provider()==null?"":" and lower(provider)=?")+" order by created_at desc,operation_id desc limit 11";
            Object[] ingestionArgs=f.provider()==null?new Object[]{instrumentId}:new Object[]{instrumentId,f.provider()};
            var ingestions=jdbc.query(ingestionSql,(rs,n)->new IngestionSummary(rs.getString("operation_id"),rs.getString("state"),rs.getString("version_id"),AdminMarketErrors.safe(rs.getString("error_code")),instant(rs,"created_at"),instant(rs,"finished_at")),ingestionArgs);
            List<RefreshSummary> refreshes=f.provider()!=null&&!f.provider().equals("baostock")?List.of():jdbc.query("select operation_id,state,target_date,version_id,error_code,created_at,finished_at from market_refresh_receipt where instrument_id=? order by created_at desc,operation_id desc limit 11",(rs,n)->new RefreshSummary(rs.getString("operation_id"),rs.getString("state"),date(rs,"target_date"),rs.getString("version_id"),AdminMarketErrors.safe(rs.getString("error_code")),instant(rs,"created_at"),instant(rs,"finished_at")),instrumentId);
            return new VersionPage(now,DEFINITION,instrumentId,f.provider(),items,next,ingestions.stream().limit(10).toList(),refreshes.stream().limit(10).toList(),ingestions.size()>10,refreshes.size()>10);
        });
    }
    public VersionDetail detail(String instrumentId,UUID versionId,DetailFilter f,Instant now) {
        return query(()->{
            requireInstrument(instrumentId);
            var versions=jdbc.query("select "+VERSION_COLUMNS+",v.content_hash,v.source_payload_hash,(select h.revision from instrument_data_head h where h.instrument_id=v.instrument_id and h.provider=v.provider and h.price_basis=v.price_basis and h.version_id=v.version_id) head_revision from market_data_version v where v.instrument_id=? and v.version_id=?",(rs,n)->new VersionMetadata(rs.getString("version_id"),rs.getString("provider"),rs.getString("price_basis"),rs.getString("status"),rs.getString("quality"),date(rs,"coverage_start"),date(rs,"coverage_end"),instant(rs,"fetched_at"),instant(rs,"published_at"),rs.getBoolean("current_ref"),hash(rs.getString("content_hash")),hash(rs.getString("source_payload_hash")),rs.getObject("head_revision")==null?null:Long.toString(rs.getLong("head_revision"))),instrumentId,versionId.toString());
            if(versions.isEmpty())throw notFound();var v=versions.get(0);
            var bars=jdbc.query("select trade_date,open_price,high_price,low_price,close_price,volume_shares,amount_yuan,trade_status from market_daily_bar where version_id=? and trade_date>=? and trade_date<=? order by trade_date",(rs,n)->new DiagnosticBar(date(rs,"trade_date"),rs.getBigDecimal("open_price"),rs.getBigDecimal("high_price"),rs.getBigDecimal("low_price"),rs.getBigDecimal("close_price"),rs.getBigDecimal("volume_shares"),rs.getBigDecimal("amount_yuan"),rs.getInt("trade_status")),versionId.toString(),f.from(),f.to());
            var calendar=jdbc.query("select calendar_date,is_open from market_calendar_day where version_id=? and calendar_date>=? and calendar_date<=? order by calendar_date",(rs,n)->new CalendarDay(date(rs,"calendar_date"),rs.getBoolean("is_open")),versionId.toString(),f.from(),f.to());
            var d=diagnostics.calculate(f,new VersionBounds(v.coverageStart(),v.coverageEnd()),bars,calendar);
            return new VersionDetail(now,DEFINITION,instrumentId,v,new Window(f.from(),f.to(),AdminMarketQuery.ZONE.getId()),d);
        });
    }
    /**
     * 38 数据质量：同一只读 RR 事务内一次读取"期望证券 + 最新 AVAILABLE 版本 + 该日 bar"，不写库、不跨库。
     * 版本口径：market_data_version 中 status='AVAILABLE' 且按 published_at desc, version_id desc 的第一条；
     * 不读取 instrument_data_head（当前头可能指向 STAGING/REJECTED），也不按 provider 优先。
     */
    private LocalDate lastOpenDate(String market,LocalDate day) {
        if ("HK".equals(market)) {
            return com.aistock.market.quotation.HongKongSessions.through(day).stream()
                .filter(com.aistock.market.quotation.TradingDay::open)
                .map(com.aistock.market.quotation.TradingDay::date)
                .max(LocalDate::compareTo).orElse(null);
        }
        if (!Set.of("SH","SZ").contains(market)) return null;
        return jdbc.queryForObject("""
            select if(count(case when d.dt=? then 1 end)=1,max(if(d.is_open=1,d.dt,null)),null)
            from independent_calendar_head h join independent_calendar_version v
              on v.version_id=h.version_id and v.provider=h.provider
            join json_table(v.candidate_json,'$.days[*]' columns(
              dt date path '$.date', is_open int path '$.open')) d
            where h.provider='baostock' and d.dt<=?
            """, LocalDate.class, day,day);
    }

    public QualityReport quality(QualityFilter f,Instant now) {
        if(f==null||f.market()==null||!AdminMarketQuery.QUALITY_MARKETS.contains(f.market())||f.date()==null
            ||f.date().getYear()<AdminMarketQuery.QUALITY_MIN_YEAR||now==null||f.date().isAfter(LocalDate.ofInstant(now,AdminMarketQuery.ZONE)))
            throw AdminMarketQuery.invalid();
        return query(()->{
            var rows=jdbc.query("""
                select i.instrument_id,coalesce(x.version_id,v.version_id) version_id,
                    if(x.version_id is null,b.open_price,j.op) open_price,
                    if(x.version_id is null,b.high_price,j.hi) high_price,
                    if(x.version_id is null,b.low_price,j.lo) low_price,
                    if(x.version_id is null,b.close_price,j.cl) close_price,
                    if(x.version_id is null,b.trade_status,j.st) trade_status,i.security_type
                from instrument i
                left join (select instrument_id,version_id,row_number() over (partition by instrument_id order by published_at desc,version_id desc) rn
                           from market_data_version where status='AVAILABLE' and left(instrument_id,2)=?) v
                  on v.instrument_id=i.instrument_id and v.rn=1
                left join market_daily_bar b on b.version_id=v.version_id and b.trade_date=?
                left join expanded_daily_head eh on eh.instrument_id=i.instrument_id and i.security_type in ('ETF','INDEX','HK_STOCK')
                left join expanded_daily_version x on x.version_id=eh.version_id and x.instrument_id=i.instrument_id
                left join json_table(x.bars,'$[*]' columns(
                    dt date path '$.date',op decimal(20,6) path '$.open',hi decimal(20,6) path '$.high',
                    lo decimal(20,6) path '$.low',cl decimal(20,6) path '$.close',st int path '$.tradeStatus'
                )) j on j.dt=?
                        where i.demo_only=false and i.listing_status='ACTIVE' and left(i.instrument_id,2)=?
                order by i.instrument_id
                """,(rs,n)->new MarketDataQuality.Row(rs.getString("instrument_id"),rs.getString("version_id"),rs.getBigDecimal("open_price"),rs.getBigDecimal("high_price"),rs.getBigDecimal("low_price"),rs.getBigDecimal("close_price"),rs.getObject("trade_status")==null?null:rs.getInt("trade_status"),rs.getString("security_type")),f.market(),f.date(),f.date(),f.market());
            var outcome=MarketDataQuality.calculate(f.market(),f.date(),rows);
            return new QualityReport(now,MarketDataQuality.DEFINITION,f.market(),f.date(),outcome.expectedCount(),outcome.coveredCount(),outcome.missingCount(),outcome.coveragePercent(),outcome.reasons(),outcome.missing(),MarketDataQuality.DETAIL_LIMIT,outcome.detailTruncated(),MarketDataQuality.failedTasks(f.date()),outcome.bySecurityType(),lastOpenDate(f.market(),f.date()));
        });
    }
    private void requireInstrument(String id) {if(id==null||!id.matches(AdminMarketQuery.INSTRUMENT))throw notFound();if(Objects.requireNonNull(jdbc.queryForObject("select count(*) from instrument where instrument_id=? and demo_only=false",Integer.class,id))!=1)throw notFound();}
    private <T> T query(Supplier<T> action) {
        try{return read.execute(status->action.get());}
        catch(DataAccessException|TransactionException|IllegalArgumentException e){throw new BusinessException("MARKET_ADMIN_UNAVAILABLE","行情管理数据暂不可用，请稍后重试",HttpStatus.SERVICE_UNAVAILABLE);}
    }
    private static VersionSummary version(ResultSet rs)throws SQLException {return new VersionSummary(rs.getString("version_id"),rs.getString("provider"),rs.getString("price_basis"),rs.getString("status"),rs.getString("quality"),date(rs,"coverage_start"),date(rs,"coverage_end"),instant(rs,"fetched_at"),instant(rs,"published_at"),rs.getBoolean("current_ref"));}
    private static Instant instant(ResultSet rs,String key)throws SQLException {var t=rs.getTimestamp(key);return t==null?null:t.toInstant();}
    private static LocalDate date(ResultSet rs,String key)throws SQLException {var d=rs.getDate(key);return d==null?null:d.toLocalDate();}
    private static String hash(String value) {return value!=null&&value.matches("[a-fA-F0-9]{64}")?value:null;}
    private static BusinessException notFound() {return new BusinessException("MARKET_ADMIN_RESOURCE_NOT_FOUND","未找到该股票或所属行情版本",HttpStatus.NOT_FOUND);}
}
