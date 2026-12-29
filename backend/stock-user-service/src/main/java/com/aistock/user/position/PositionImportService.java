package com.aistock.user.position;

import com.aistock.common.ApiResponse;
import com.aistock.common.BusinessException;
import com.aistock.user.session.Identity;
import com.aistock.user.watchlist.MarketIdentityClient;
import feign.FeignException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import com.aistock.user.portfolio.PortfolioLedgerService;
import org.springframework.stereotype.Service;
import static com.aistock.user.position.PositionImportRecords.*;

@Service
public class PositionImportService {
    private static final int MAX_CSV_BYTES=65536;
    private final PositionImportRepository repo;
    private final MarketIdentityClient market;
    private final String token;
    private final Clock clock;
    private final int maxItems;
    private final long maxQuantity;
    private final BigDecimal maxCost;
    private final PortfolioLedgerService ledger;

    public PositionImportService(PositionImportRepository repo,MarketIdentityClient market,
            @Value("${aistock.internal.token:}")String token,Clock clock,
            @Value("${aistock.positions.max-items:100}")int maxItems,
            @Value("${aistock.positions.max-quantity:1000000000}")long maxQuantity,
            @Value("${aistock.positions.max-average-cost:1000000}")BigDecimal maxCost){
        this(repo,market,token,clock,maxItems,maxQuantity,maxCost,null);
    }

    @Autowired
    public PositionImportService(PositionImportRepository repo,MarketIdentityClient market,
            @Value("${aistock.internal.token:}")String token,Clock clock,
            @Value("${aistock.positions.max-items:100}")int maxItems,
            @Value("${aistock.positions.max-quantity:1000000000}")long maxQuantity,
            @Value("${aistock.positions.max-average-cost:1000000}")BigDecimal maxCost,
            PortfolioLedgerService ledger){
        if(maxItems<1||maxItems>1000||maxQuantity<1||maxCost.signum()<0)throw new IllegalArgumentException("Invalid position import limits");
        this.repo=repo;this.market=market;this.token=token;this.clock=clock;this.maxItems=maxItems;this.maxQuantity=maxQuantity;this.maxCost=maxCost;this.ledger=ledger;
    }

    private void ensureEditable(Identity owner){
        if(ledger!=null&&ledger.active(owner.userId()))
            throw PositionRepository.error("PORTFOLIO_LEDGER_ACTIVE","组合账本已启用，手工持仓仅作为期初记录，不能再通过 CSV 导入修改",409);
    }

    public Preview preflight(Identity owner,String csv){
        ensureEditable(owner);
        ParsedCsv parsed=parseCsv(csv);
        if(!parsed.globalErrors.isEmpty()){
            var snapshot=repo.snapshot(owner.userId());
            return new Preview(Long.toString(snapshot.revision()),false,List.copyOf(parsed.globalErrors),List.of(),List.of(),0,0,0,0);
        }
        validateMarket(parsed.candidates);
        var snapshot=repo.snapshot(owner.userId());
        return buildPreview(parsed,snapshot);
    }

    public Receipt apply(Identity owner,UUID requestId,long expectedRevision,String csv){
        ensureEditable(owner);
        if(requestId==null||expectedRevision<0)throw PositionRepository.error("VALIDATION_FAILED","导入请求格式不正确",400);
        ParsedCsv parsed=parseCsv(csv);
        if(!parsed.globalErrors.isEmpty()||parsed.candidates.stream().anyMatch(c->!c.errors.isEmpty()))throw invalid();
        List<Target> targets=parsed.candidates.stream().map(c->new Target(c.normalizedInstrument,c.quantityValue,c.costValue))
                .sorted(Comparator.comparing(Target::instrumentId)).toList();
        String hash=hash(expectedRevision,targets);
        var saved=repo.findReceipt(owner.userId(),requestId);
        if(saved!=null){
            if(!saved.hash().equals(hash))throw PositionRepository.error("POSITION_REQUEST_CONFLICT","请求编号已用于不同导入，请重新核对",409);
            return saved.receipt();
        }
        validateMarket(parsed.candidates);
        if(parsed.candidates.stream().anyMatch(c->!c.errors.isEmpty()))throw invalid();
        return repo.apply(owner.userId(),requestId,expectedRevision,targets,hash,clock.instant(),maxItems);
    }

    public Receipt operation(Identity owner,UUID requestId){
        return repo.operation(owner.userId(),requestId);
    }

    private ParsedCsv parseCsv(String csv){
        if(csv==null)throw PositionRepository.error("VALIDATION_FAILED","请输入 CSV 内容",400);
        if(csv.getBytes(StandardCharsets.UTF_8).length>MAX_CSV_BYTES)throw PositionRepository.error("POSITION_IMPORT_TOO_LARGE","CSV 文件超过大小限制",413);
        var parsed=PositionCsvParser.parse(csv);
        var globalErrors=new ArrayList<>(parsed.errors());
        var candidates=new ArrayList<Candidate>();
        if(globalErrors.isEmpty()){
            if(parsed.rows().size()>maxItems){globalErrors.add("一次最多导入 "+maxItems+" 行持仓");}
            else for(var row:parsed.rows())candidates.add(candidate(row));
        }
        if(globalErrors.isEmpty()){
            var groups=new LinkedHashMap<String,List<Candidate>>();
            for(var candidate:candidates)if(candidate.normalizedInstrument!=null)groups.computeIfAbsent(candidate.normalizedInstrument,key->new ArrayList<>()).add(candidate);
            for(var group:groups.values())if(group.size()>1)for(var candidate:group)candidate.errors.add("同一股票代码在文件中重复出现");
        }
        return new ParsedCsv(globalErrors,candidates);
    }

    private Candidate candidate(PositionCsvParser.CsvRow row){
        List<String> fields=row.fields();
        if(fields.size()!=3){
            var candidate=new Candidate(row.line(),fields.size()>0?fields.get(0).trim():"",fields.size()>1?fields.get(1).trim():"",fields.size()>2?fields.get(2).trim():"");
            candidate.errors.add("每行必须为 3 列：instrumentId,quantity,averageCost");
            return candidate;
        }
        String rawInstrument=fields.get(0).trim(),rawQuantity=fields.get(1).trim(),rawCost=fields.get(2).trim();
        String normalizedInstrument=rawInstrument.toUpperCase(Locale.ROOT);
        var candidate=new Candidate(row.line(),rawInstrument,rawQuantity,rawCost);
        if(normalizedInstrument.matches("(SH|SZ)[0-9]{6}")){candidate.normalizedInstrument=normalizedInstrument;candidate.instrumentId=normalizedInstrument;}
        else candidate.errors.add("股票代码须为 SH/SZ 加 6 位数字");
        try{long quantity=PositionRules.quantity(rawQuantity,maxQuantity);candidate.quantityValue=quantity;candidate.quantity=Long.toString(quantity);}
        catch(BusinessException invalid){candidate.errors.add("持仓股数须为正整数且不超过上限");}
        try{BigDecimal cost=PositionRules.cost(rawCost,maxCost);candidate.costValue=cost;candidate.averageCost=cost.toPlainString();}
        catch(BusinessException invalid){candidate.errors.add("平均成本须为非负数、不超过上限且最多保留 6 位小数");}
        return candidate;
    }

    private void validateMarket(List<Candidate> candidates){
        Set<String> codes=new LinkedHashSet<>();
        for(var candidate:candidates)if(candidate.normalizedInstrument!=null)codes.add(candidate.normalizedInstrument);
        if(codes.isEmpty())return;
        if(token==null||token.isBlank())throw unavailable();
        Map<String,MarketIdentityClient.InstrumentView> found=new LinkedHashMap<>();
        for(String code:codes){
            try{
                ApiResponse<MarketIdentityClient.InstrumentView> response=market.get(code,token);
                var item=response!=null&&"OK".equals(response.code())?response.data():null;
                if(item!=null&&!item.demoOnly()&&code.equals(item.instrumentId())&&"stock-market-service".equals(item.sourceService()))found.put(code,item);
            }catch(FeignException error){
                if(error.status()!=404)throw unavailable();
            }catch(RuntimeException error){throw unavailable();}
        }
        for(var candidate:candidates){
            if(candidate.normalizedInstrument==null)continue;
            var item=found.get(candidate.normalizedInstrument);
            if(item==null)candidate.errors.add("证券不存在或未核验");
            else candidate.displayName=item.name()==null||item.name().isBlank()?candidate.normalizedInstrument:item.name();
        }
    }

    private Preview buildPreview(ParsedCsv parsed,PositionImportRepository.Snapshot snapshot){
        Map<String,PositionImportRepository.PositionRow> current=new LinkedHashMap<>();
        for(var row:snapshot.items())current.put(row.instrumentId(),row);
        Set<String> targetCodes=new HashSet<>();
        for(var candidate:parsed.candidates)if(candidate.normalizedInstrument!=null)targetCodes.add(candidate.normalizedInstrument);
        var rows=new ArrayList<PreviewRow>();
        var globalErrors=new ArrayList<>(parsed.globalErrors);
        int created=0,updated=0,unchanged=0;
        boolean anyErrors=false;
        for(var candidate:parsed.candidates){
            var existing=candidate.normalizedInstrument==null?null:current.get(candidate.normalizedInstrument);
            String action;
            if(!candidate.errors.isEmpty()){action="INVALID";anyErrors=true;}
            else if(existing==null){action="CREATE";created++;}
            else if(existing.quantity()==candidate.quantityValue&&existing.averageCost().compareTo(candidate.costValue)==0){action="UNCHANGED";unchanged++;}
            else{action="UPDATE";updated++;}
            rows.add(new PreviewRow(candidate.line,candidate.instrumentId,candidate.displayName,candidate.quantity,candidate.averageCost,
                    action,existing==null?null:Long.toString(existing.quantity()),existing==null?null:existing.averageCost().toPlainString(),
                    List.copyOf(candidate.errors)));
        }
        if(!anyErrors&&snapshot.items().size()+created>maxItems)
            globalErrors.add("导入后将超过最多 "+maxItems+" 条持仓（当前 "+snapshot.items().size()+" 条，新增 "+created+" 条）");
        var retained=snapshot.items().stream().filter(row->!targetCodes.contains(row.instrumentId()))
                .map(row->new Retained(row.instrumentId(),Long.toString(row.quantity()),row.averageCost().toPlainString())).toList();
        boolean valid=globalErrors.isEmpty()&&!anyErrors&&!rows.isEmpty();
        return new Preview(Long.toString(snapshot.revision()),valid,List.copyOf(globalErrors),rows,retained,created,updated,unchanged,retained.size());
    }

    static String hash(long expectedRevision,List<Target> targets){
        var sorted=new ArrayList<>(targets);
        sorted.sort(Comparator.comparing(Target::instrumentId));
        var text=new StringBuilder("POSITION_IMPORT_V1|").append(expectedRevision).append('|');
        for(var target:sorted)text.append(target.instrumentId()).append('|').append(target.quantity()).append('|').append(target.averageCost().toPlainString()).append('|');
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.toString().getBytes(StandardCharsets.UTF_8)));}
        catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }

    private static BusinessException invalid(){return PositionRepository.error("POSITION_IMPORT_INVALID","导入内容未通过校验，请重新预检",422);}
    private static BusinessException unavailable(){return PositionRepository.error("MARKET_SERVICE_UNAVAILABLE","行情身份服务暂不可用，原持仓仍可维护",503);}

    private static final class ParsedCsv {
        final List<String> globalErrors;final List<Candidate> candidates;
        ParsedCsv(List<String> globalErrors,List<Candidate> candidates){this.globalErrors=globalErrors;this.candidates=candidates;}
    }
    private static final class Candidate {
        final int line;String instrumentId;String normalizedInstrument;String displayName;
        String quantity;String averageCost;long quantityValue;BigDecimal costValue;
        final List<String> errors=new ArrayList<>();
        Candidate(int line,String instrumentId,String quantity,String averageCost){this.line=line;this.instrumentId=instrumentId;this.quantity=quantity;this.averageCost=averageCost;}
    }
}
