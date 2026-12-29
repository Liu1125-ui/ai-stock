package com.aistock.market.quotation;

import com.aistock.common.BusinessException;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * 回测历史范围与覆盖披露只读查询：证券上市/退市、退市目录、RAW 日线版本覆盖、
 * 区间正常/停牌日数量、当前行业快照覆盖与市场元数据覆盖统计。不写库、不重算历史行业。
 */
@Service
public class BacktestCoverageService {
    private static final ZoneId SHANGHAI=ZoneId.of("Asia/Shanghai");
    private static final String INSTRUMENT="(SH|SZ)[0-9]{6}";
    private final JdbcTemplate db;
    private final Clock clock;

    public BacktestCoverageService(JdbcTemplate db,Clock clock){
        this.db=db;this.clock=clock;
    }

    public record Coverage(
            String instrumentId,String listingStatus,String market,String securityType,
            String ipoDate,String outDate,
            boolean inDelistedCatalog,String catalogListDate,String catalogDelistDate,
            String dataVersionId,String versionCoverageStart,String versionCoverageEnd,
            boolean versionCoversRequestedStart,boolean versionCoversRequestedEnd,
            int normalBarCount,int suspendedBarCount,String firstBarDate,String lastBarDate,
            String industryName,String industryCode,String industryStandard,String industrySnapshotDate,
            boolean historicalIndustryAvailable,
            int marketStockCount,int ipoDateCoveredCount,int delistedCatalogCount,
            int industryCurrentMemberCount,int industryHistoryRowCount,int industryHistorySymbolCount,
            List<String> disclosures){
    }

    public Coverage coverage(String instrumentId,LocalDate from,LocalDate to){
        return coverage(instrumentId,from,to,null);
    }

    public Coverage coverage(String instrumentId,LocalDate from,LocalDate to,String dataVersionId){
        LocalDate today=clock.instant().atZone(SHANGHAI).toLocalDate();
        if(instrumentId==null||!instrumentId.matches(INSTRUMENT)||from==null||to==null
                ||from.isAfter(to)||from.isBefore(LocalDate.of(1990,1,1))||to.isAfter(today)
                ||(dataVersionId!=null&&!dataVersionId.matches("[A-Za-z0-9_-]{1,36}")))
            throw new BusinessException("VALIDATION_FAILED","请输入有效的沪深代码和日期区间",HttpStatus.BAD_REQUEST);

        InstrumentRow instrument=db.query("SELECT instrument_id,listing_status,market,security_type,ipo_date,out_date "
                        +"FROM instrument WHERE instrument_id=? AND demo_only=false",
                (rs,n)->new InstrumentRow(rs.getString("instrument_id"),rs.getString("listing_status"),
                        rs.getString("market"),rs.getString("security_type"),date(rs,"ipo_date"),date(rs,"out_date")),
                instrumentId).stream().findFirst().orElse(null);
        if(instrument==null)
            throw new BusinessException("RESOURCE_NOT_FOUND","证券目录不存在该标的",HttpStatus.NOT_FOUND);

        DelistedRow catalog=db.query("SELECT list_date,delist_date FROM public_delisted_security WHERE instrument_id=?",
                (rs,n)->new DelistedRow(date(rs,"list_date"),date(rs,"delist_date")),instrumentId)
                .stream().findFirst().orElse(null);

        VersionRow version=dataVersionId==null?db.query("SELECT v.version_id,v.coverage_start,v.coverage_end,v.provider "
                        +"FROM instrument_data_head h "
                        +"JOIN market_data_version v ON v.version_id=h.version_id AND v.instrument_id=h.instrument_id "
                        +"AND v.provider=h.provider AND v.price_basis=h.price_basis "
                        +"JOIN instrument i ON i.instrument_id=h.instrument_id "
                        +"WHERE h.instrument_id=? AND h.provider='baostock' AND h.price_basis='RAW' "
                        +"AND v.status='AVAILABLE' AND i.demo_only=false",
                (rs,n)->new VersionRow(rs.getString("version_id"),date(rs,"coverage_start"),date(rs,"coverage_end"),rs.getString("provider")),
                instrumentId).stream().findFirst().orElse(null)
                : db.query("SELECT version_id,coverage_start,coverage_end,provider FROM market_data_version "
                        +"WHERE version_id=? AND instrument_id=? AND provider IN ('baostock','tushare') "
                        +"AND price_basis='RAW' AND status='AVAILABLE'",
                (rs,n)->new VersionRow(rs.getString("version_id"),date(rs,"coverage_start"),date(rs,"coverage_end"),rs.getString("provider")),
                dataVersionId,instrumentId).stream().findFirst().orElseThrow(()->new BusinessException(
                        "RESOURCE_NOT_FOUND","找不到本次回测使用的 RAW 日线版本",HttpStatus.NOT_FOUND));

        int normal=0,suspended=0;
        LocalDate firstBar=null,lastBar=null;
        boolean coversStart=false,coversEnd=false;
        if(version!=null){
            BarStats stats=db.queryForObject("SELECT COUNT(*) AS total,"
                            +"COALESCE(SUM(CASE WHEN trade_status=1 THEN 1 ELSE 0 END),0) AS normal_count,"
                            +"COALESCE(SUM(CASE WHEN trade_status<>1 THEN 1 ELSE 0 END),0) AS suspended_count,"
                            +"MIN(trade_date) AS first_date,MAX(trade_date) AS last_date "
                            +"FROM market_daily_bar WHERE version_id=? AND trade_date BETWEEN ? AND ?",
                    (rs,n)->new BarStats(rs.getInt("normal_count"),rs.getInt("suspended_count"),
                            date(rs,"first_date"),date(rs,"last_date")),
                    version.versionId(),Date.valueOf(from),Date.valueOf(to));
            if(stats!=null){
                normal=stats.normalCount();suspended=stats.suspendedCount();
                firstBar=stats.firstBar();lastBar=stats.lastBar();
            }
            coversStart=version.coverageStart()!=null&&!version.coverageStart().isAfter(from);
            coversEnd=version.coverageEnd()!=null&&!version.coverageEnd().isBefore(to);
        }

        IndustryRow industry=db.query("SELECT m.industry_name,m.industry_code,m.standard,s.snapshot_date "
                        +"FROM industry_snapshot_member m JOIN industry_snapshot s ON s.snapshot_id=m.snapshot_id "
                        +"WHERE s.status='CURRENT' AND m.instrument_id=? "
                        +"ORDER BY s.imported_at DESC,s.snapshot_id DESC LIMIT 1",
                (rs,n)->new IndustryRow(rs.getString("industry_name"),rs.getString("industry_code"),
                        rs.getString("standard"),date(rs,"snapshot_date")),instrumentId)
                .stream().findFirst().orElse(null);

        MarketCounts counts=db.queryForObject("SELECT COUNT(*) AS total,"
                        +"COALESCE(SUM(CASE WHEN ipo_date IS NOT NULL THEN 1 ELSE 0 END),0) AS ipo_covered "
                        +"FROM instrument WHERE demo_only=false AND market IN ('SH','SZ') AND security_type='STOCK'",
                (rs,n)->new MarketCounts(rs.getInt("total"),rs.getInt("ipo_covered")));
        int delistedCatalog=count("SELECT COUNT(*) FROM public_delisted_security");
        int industryMembers=count("SELECT COUNT(*) FROM industry_snapshot_member m "
                +"JOIN industry_snapshot s ON s.snapshot_id=m.snapshot_id WHERE s.status='CURRENT'");
        HistoryCounts history=db.queryForObject("SELECT COUNT(*) AS total,COUNT(DISTINCT symbol) AS symbols "
                        +"FROM sw_industry_history WHERE snapshot_id=(SELECT MAX(snapshot_id) FROM sw_industry_history)",
                (rs,n)->new HistoryCounts(rs.getInt("total"),rs.getInt("symbols")));

        List<String> disclosures=new ArrayList<>();
        String providerLabel=(version!=null&&version.provider()!=null&&!version.provider().isBlank())?version.provider():"baostock";
        disclosures.add("数据口径：仅使用所选证券已归档的 "+providerLabel+" RAW 不复权正常日线；停牌日（trade_status≠1）不参与信号与成交；"
                +"忽略分红、送股、转增与配股，价格不做复权。");
        disclosures.add("上市与退市：证券状态、上市日期和退市日期来自行情库目录；退市目录仅登记曾终止上市的证券，"
                +"存在退市目录记录不代表其历史行情完整。");
        disclosures.add("行业范围：系统仅保留当前单期行业快照；申万历史行业仅登记代码级变动，本次回测不使用行业过滤，"
                +"无法按回测当日还原行业成员。");
        disclosures.add("偏差披露：本次为单标的路径回测，未构建包含已退市证券与当日行业成员的全市场股票池，存在幸存者偏差；"
                +"结果不代表全市场无偏表现，也不构成投资建议。");
        if(version==null)disclosures.add("未找到该证券可用的 RAW 日线版本，数据覆盖不可用。");
        else{
            if(!coversStart)disclosures.add("数据版本覆盖起始日 "+(version.coverageStart()==null?"缺失":version.coverageStart())
                    +" 晚于回测开始日 "+from+"，区间前段未覆盖。");
            if(!coversEnd)disclosures.add("数据版本覆盖截止日 "+(version.coverageEnd()==null?"缺失":version.coverageEnd())
                    +" 早于回测结束日 "+to+"，区间后段未覆盖。");
        }
        if(suspended>0)disclosures.add("区间内另有 "+suspended+" 个停牌日（trade_status≠1），已从正常交易日序列中剔除。");
        if(catalog!=null)disclosures.add("该证券列入公开退市目录（上市 "+(catalog.listDate()==null?"未记录":catalog.listDate())
                +"，退市/暂停 "+(catalog.delistDate()==null?"未记录":catalog.delistDate())+"）；退市后的区间无行情不代表可交易。");
        if(instrument.ipoDate()==null)disclosures.add("证券目录缺少上市日期，无法核验区间是否早于上市日。");
        if(industry==null)disclosures.add("当前行业快照未包含该证券，当前行业覆盖缺失。");

        return new Coverage(instrument.instrumentId(),instrument.listingStatus(),instrument.market(),instrument.securityType(),
                text(instrument.ipoDate()),text(instrument.outDate()),
                catalog!=null,text(catalog==null?null:catalog.listDate()),text(catalog==null?null:catalog.delistDate()),
                version==null?null:version.versionId(),text(version==null?null:version.coverageStart()),
                text(version==null?null:version.coverageEnd()),coversStart,coversEnd,
                normal,suspended,text(firstBar),text(lastBar),
                industry==null?null:industry.name(),industry==null?null:industry.code(),
                industry==null?null:industry.standard(),text(industry==null?null:industry.snapshotDate()),
                false,counts.total(),counts.ipoCovered(),delistedCatalog,industryMembers,
                history==null?0:history.rows(),history==null?0:history.symbols(),
                List.copyOf(disclosures));
    }

    private int count(String sql){
        Integer value=db.queryForObject(sql,Integer.class);
        return value==null?0:value;
    }
    private static String text(LocalDate value){return value==null?null:value.toString();}
    private static LocalDate date(ResultSet rs,String column)throws SQLException{
        Date value=rs.getDate(column);
        return value==null?null:value.toLocalDate();
    }
    private record InstrumentRow(String instrumentId,String listingStatus,String market,String securityType,
                                 LocalDate ipoDate,LocalDate outDate){}
    private record DelistedRow(LocalDate listDate,LocalDate delistDate){}
    private record VersionRow(String versionId,LocalDate coverageStart,LocalDate coverageEnd,String provider){}
    private record BarStats(int normalCount,int suspendedCount,LocalDate firstBar,LocalDate lastBar){}
    private record IndustryRow(String name,String code,String standard,LocalDate snapshotDate){}
    private record MarketCounts(int total,int ipoCovered){}
    private record HistoryCounts(int rows,int symbols){}
}
