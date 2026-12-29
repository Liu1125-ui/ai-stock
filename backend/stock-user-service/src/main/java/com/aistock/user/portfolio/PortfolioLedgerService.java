package com.aistock.user.portfolio;

import com.aistock.common.BusinessException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static com.aistock.user.portfolio.PortfolioLedgerRecords.*;

/** 真实组合账本：期初持仓快照 + 追加式流水（买卖、分红、费用、出入金、更正），不连接券商、不自动交易。 */
@Service
public class PortfolioLedgerService {
    private static final Pattern INSTRUMENT=Pattern.compile("(SH|SZ)[0-9]{6}");
    private static final Pattern DATE=Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");
    private static final Pattern UUID_TEXT=Pattern.compile("[a-fA-F0-9]{8}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{4}-[a-fA-F0-9]{12}");
    private static final Pattern UNSIGNED_YUAN=Pattern.compile("(0|[1-9][0-9]{0,10})(\\.[0-9]{1,2})?");
    private static final Pattern SIGNED_YUAN=Pattern.compile("-?(0|[1-9][0-9]{0,10})(\\.[0-9]{1,2})?");
    private static final Set<String> TYPES=Set.of("BUY","SELL","DIVIDEND","FEE","DEPOSIT","WITHDRAW","CORRECTION");
    private static final ZoneId SHANGHAI=ZoneId.of("Asia/Shanghai");

    private final JdbcTemplate db;
    private final TransactionTemplate write;
    private final ObjectMapper json;
    private final Clock clock;

    @Autowired
    public PortfolioLedgerService(JdbcTemplate db,PlatformTransactionManager manager,ObjectMapper json,Clock clock){
        this.db=db;this.json=json;this.clock=clock;
        this.write=new TransactionTemplate(manager);
    }

    // ---------- 对外查询 ----------

    public boolean active(UUID owner){
        return Boolean.TRUE.equals(db.query("SELECT 1 FROM portfolio_ledger WHERE user_id=?",rs->rs.next()?Boolean.TRUE:null,owner.toString()));
    }

    public LedgerState state(UUID owner){
        LedgerData data=loadLedger(owner,false);
        if(data==null)return new LedgerState(false,null,0,0,List.of(),List.of(),0,null);
        return buildState(data);
    }

    public TransactionList transactions(UUID owner){
        LedgerData data=loadLedger(owner,false);
        if(data==null)return new TransactionList(List.of());
        return new TransactionList(data.rows().stream().map(PortfolioLedgerService::view).toList());
    }

    /** 供估值/分析读取账本原始数据；未启用返回 null。 */
    public LedgerData data(UUID owner){
        return loadLedger(owner,false);
    }

    /** 推导某一日期（含当日流水）的现金与持仓，供估值/分析/对账使用。 */
    public DerivedState derivedAt(LedgerData data,LocalDate asOf){
        Timeline timeline=new Timeline();
        timeline.applyOpening(data.opening());
        for(TxRow row:data.rows()){
            if(row.tradeDate().isAfter(asOf))continue;
            timeline.apply(row);
        }
        return timeline.result();
    }

    /** 推导截至当前账本流水的完整状态（与 save 的过期判断共用）。 */
    public DerivedState derivedNow(LedgerData data){
        Timeline timeline=new Timeline();
        timeline.applyOpening(data.opening());
        for(TxRow row:data.rows())timeline.apply(row);
        return timeline.result();
    }

    // ---------- 启用账本 ----------

    public LedgerState open(UUID owner,String startDateText){
        if(startDateText==null||!DATE.matcher(startDateText).matches())throw malformed();
        LocalDate startDate;
        try{startDate=LocalDate.parse(startDateText);}catch(RuntimeException error){throw invalidInput("启用日期格式不正确");}
        if(startDate.isBefore(LocalDate.of(1990,1,1))||startDate.isAfter(today()))throw invalidInput("启用日期不能晚于今天");
        Instant now=clock.instant();
        return write.execute(status->{
            db.update("INSERT INTO position_book(user_id,revision,updated_at) VALUES (?,0,?) ON DUPLICATE KEY UPDATE user_id=user_id",owner.toString(),utc(now));
            db.queryForList("SELECT revision FROM position_book WHERE user_id=? FOR UPDATE",owner.toString());
            List<Object[]> existing=db.query("SELECT start_date FROM portfolio_ledger WHERE user_id=? FOR UPDATE",
                    (rs,n)->new Object[]{rs.getObject("start_date",LocalDate.class)},owner.toString());
            if(!existing.isEmpty()){
                LocalDate stored=(LocalDate)existing.get(0)[0];
                if(stored.equals(startDate))return buildState(loadLedger(owner,false));
                throw error("PORTFOLIO_LEDGER_ALREADY_OPEN","组合账本已启用，不能重复启用或修改启用日期",409);
            }
            List<OpeningPosition> opening=db.query("SELECT instrument_id,quantity,average_cost FROM `position` WHERE user_id=? ORDER BY instrument_id",
                    (rs,n)->new OpeningPosition(rs.getString("instrument_id"),rs.getLong("quantity"),rs.getBigDecimal("average_cost").setScale(6,RoundingMode.HALF_UP).toPlainString()),owner.toString());
            String openingJson;
            try{openingJson=json.writeValueAsString(opening);}catch(java.io.IOException error){throw new IllegalStateException("Opening snapshot serialization failed",error);}
            db.update("INSERT INTO portfolio_ledger(user_id,start_date,opening_json,revision,opened_at,updated_at) VALUES (?,?,?,0,?,?)",
                    owner.toString(),java.sql.Date.valueOf(startDate),openingJson,utc(now),utc(now));
            return buildState(loadLedger(owner,false));
        });
    }

    // ---------- 追加流水 ----------

    public TransactionResult append(UUID owner,TransactionInput input){
        Draft draft=parse(input);
        Instant now=clock.instant();
        return write.execute(status->{
            var locked=db.queryForList("SELECT user_id FROM user_account WHERE user_id=? FOR UPDATE",owner.toString());
            if(locked.isEmpty())throw error("AUTH_REQUIRED","请先登录",401);
            LedgerData data=loadLedger(owner,true);
            if(data==null)throw error("PORTFOLIO_LEDGER_NOT_OPEN","请先启用组合账本",409);
            if(draft.tradeDate.isBefore(data.startDate()))throw invalidInput("流水日期不能早于账本启用日期");
            if(draft.tradeDate.isAfter(today()))throw invalidInput("流水日期不能晚于今天");
            for(TxRow row:data.rows()){
                if(row.txId().equalsIgnoreCase(draft.txId)){
                    if(row.payloadHash().equals(draft.hash)){
                        return new TransactionResult(view(row),buildState(data));
                    }
                    throw error("REQUEST_CONFLICT","请求编号已用于不同流水，请重新核对",409);
                }
            }
            if(data.rows().size()>=MAX_TX)throw error("PORTFOLIO_LEDGER_LIMIT","组合流水已达 "+MAX_TX+" 条上限",422);
            long nextSeq=data.rows().stream().mapToLong(TxRow::seq).max().orElse(0)+1;
            TxRow candidate=new TxRow(nextSeq,draft.txId,draft.type,draft.instrumentId,draft.tradeDate,
                    draft.quantity,draft.priceFen,draft.feeFen,draft.amountFen,draft.note,draft.hash,now);
            List<TxRow> rows=new ArrayList<>(data.rows());
            rows.add(candidate);
            rows.sort(Comparator.comparing(TxRow::tradeDate).thenComparingLong(TxRow::seq));
            Timeline timeline=new Timeline();
            timeline.applyOpening(data.opening());
            for(TxRow row:rows)timeline.apply(row);
            db.update("INSERT INTO portfolio_tx(user_id,seq_no,tx_id,type,instrument_id,trade_date,quantity,price_fen,fee_fen,amount_fen,note,payload_hash,created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    owner.toString(),nextSeq,candidate.txId(),candidate.type(),candidate.instrumentId(),
                    java.sql.Date.valueOf(candidate.tradeDate()),candidate.quantity()==null?null:candidate.quantity(),
                    candidate.priceFen()==null?null:Math.toIntExact(candidate.priceFen()),candidate.feeFen(),candidate.amountFen(),
                    candidate.note(),candidate.payloadHash(),utc(now));
            db.update("UPDATE portfolio_ledger SET revision=revision+1,updated_at=? WHERE user_id=?",utc(now),owner.toString());
            LedgerData updated=loadLedger(owner,false);
            return new TransactionResult(view(candidate),buildState(updated));
        });
    }

    // ---------- 存储读取 ----------

    private LedgerData loadLedger(UUID owner,boolean forUpdate){
        String sql="SELECT start_date,opening_json,revision,opened_at,updated_at FROM portfolio_ledger WHERE user_id=?"+(forUpdate?" FOR UPDATE":"");
        List<LedgerData> ledgers=db.query(sql,(rs,n)->{
            LocalDate startDate=rs.getObject("start_date",LocalDate.class);
            String openingRaw=rs.getString("opening_json");
            List<OpeningPosition> opening;
            try{opening=json.readValue(openingRaw,new TypeReference<List<OpeningPosition>>(){});}
            catch(java.io.IOException error){throw new IllegalStateException("Invalid portfolio opening snapshot",error);}
            long revision=rs.getLong("revision");
            Instant openedAt=instant(rs,"opened_at");
            Instant updatedAt=instant(rs,"updated_at");
            return new LedgerData(startDate,revision,opening,List.of(),openedAt,updatedAt);
        },owner.toString());
        if(ledgers.isEmpty())return null;
        LedgerData base=ledgers.get(0);
        List<TxRow> rows=db.query("SELECT seq_no,tx_id,type,instrument_id,trade_date,quantity,price_fen,fee_fen,amount_fen,note,payload_hash,created_at FROM portfolio_tx WHERE user_id=? ORDER BY seq_no",
                (rs,n)->{
                    Number price=(Number)rs.getObject("price_fen");
                    Number quantity=(Number)rs.getObject("quantity");
                    return new TxRow(rs.getLong("seq_no"),rs.getString("tx_id"),rs.getString("type"),rs.getString("instrument_id"),
                            rs.getObject("trade_date",LocalDate.class),quantity==null?null:quantity.longValue(),price==null?null:price.longValue(),
                            rs.getLong("fee_fen"),rs.getLong("amount_fen"),rs.getString("note"),rs.getString("payload_hash"),instant(rs,"created_at"));
                },owner.toString());
        return new LedgerData(base.startDate(),base.revision(),base.opening(),rows,base.openedAt(),base.updatedAt());
    }

    private static Instant instant(ResultSet rs,String column) throws SQLException{
        LocalDateTime local=rs.getObject(column,LocalDateTime.class);
        return local==null?null:local.toInstant(ZoneOffset.UTC);
    }
    private static LocalDateTime utc(Instant instant){return LocalDateTime.ofInstant(instant,ZoneOffset.UTC);}

    private LedgerState buildState(LedgerData data){
        DerivedState derived=derivedNow(data);
        List<LedgerPosition> opening=data.opening().stream().map(p->new LedgerPosition(p.instrumentId(),p.quantity(),p.averageCost())).toList();
        return new LedgerState(true,data.startDate().toString(),data.revision(),derived.cashFen(),opening,derived.positions(),data.rows().size(),data.openedAt().toString());
    }

    private static LedgerTransaction view(TxRow row){
        return new LedgerTransaction(row.seq(),row.txId(),row.type(),row.instrumentId(),row.tradeDate().toString(),
                row.quantity(),row.priceFen(),row.feeFen(),row.amountFen(),row.note(),row.createdAt().toString());
    }

    // ---------- 推导引擎（同时对账；任何时点现金或数量为负都拒绝） ----------

    private final class Timeline {
        private final Map<String,Position> positions=new TreeMap<>();
        private long cash;

        void applyOpening(List<OpeningPosition> opening){
            for(OpeningPosition item:opening){
                Position position=new Position();
                position.quantity=item.quantity();
                position.averageCost=new BigDecimal(item.averageCost());
                positions.put(item.instrumentId(),position);
            }
        }

        void apply(TxRow row){
            String when=row.tradeDate()+" 第 "+row.seq()+" 笔";
            switch(row.type()){
                case "BUY" -> {
                    Position position=positions.computeIfAbsent(row.instrumentId(),key->new Position());
                    long qty=row.quantity();
                    long gross=multiply(qty,row.priceFen());
                    long total=add(gross,row.feeFen(),when);
                    long nextCash=subtract(cash,total,when);
                    BigDecimal oldCost=position.averageCost==null?BigDecimal.ZERO:position.averageCost;
                    BigDecimal nextCost=oldCost.multiply(BigDecimal.valueOf(position.quantity))
                            .add(BigDecimal.valueOf(total).movePointLeft(2))
                            .divide(BigDecimal.valueOf(Math.addExact(position.quantity,qty)),6,RoundingMode.HALF_UP);
                    position.quantity=Math.addExact(position.quantity,qty);
                    position.averageCost=nextCost;
                    cash=nextCash;
                }
                case "SELL" -> {
                    Position position=positions.get(row.instrumentId());
                    long qty=row.quantity();
                    if(position==null||position.quantity<qty)throw invalidBalance("股票 "+row.instrumentId()+" 可卖数量不足（"+when+"）");
                    long gross=multiply(qty,row.priceFen());
                    long net=subtract(gross,row.feeFen(),when);
                    long nextCash=add(cash,net,when);
                    position.quantity-=qty;
                    if(position.quantity==0)position.averageCost=null;
                    cash=nextCash;
                }
                case "DIVIDEND", "FEE", "DEPOSIT", "WITHDRAW" -> cash=add(cash,row.amountFen(),when);
                case "CORRECTION" -> {
                    if(row.quantity()!=null){
                        Position position=positions.computeIfAbsent(row.instrumentId(),key->new Position());
                        if(position.averageCost==null)position.averageCost=BigDecimal.ZERO;
                        long next=add(position.quantity,row.quantity(),when);
                        if(next<0)throw invalidBalance("股票 "+row.instrumentId()+" 更正后数量为负（"+when+"）");
                        position.quantity=next;
                        if(next==0)position.averageCost=null;
                    }
                    if(row.amountFen()!=0)cash=add(cash,row.amountFen(),when);
                    if(row.amountFen()==0&&row.quantity()==null)throw invalidBalance("更正缺少数量或金额（"+when+"）");
                }
                default -> throw invalidBalance("未知流水类型（"+when+"）");
            }
        }

        DerivedState result(){
            List<LedgerPosition> list=new ArrayList<>();
            for(var entry:positions.entrySet()){
                Position position=entry.getValue();
                if(position.quantity>0){
                    String cost=(position.averageCost==null?BigDecimal.ZERO:position.averageCost).setScale(6,RoundingMode.HALF_UP).toPlainString();
                    list.add(new LedgerPosition(entry.getKey(),position.quantity,cost));
                }
            }
            return new DerivedState(cash,List.copyOf(list));
        }

        private long multiply(long a,long b){
            try{return Math.multiplyExact(a,b);}catch(ArithmeticException error){throw invalidInput("金额超出可计算范围");}
        }
        private long add(long a,long b,String when){
            long next;
            try{next=Math.addExact(a,b);}catch(ArithmeticException error){throw invalidBalance("现金或金额溢出（"+when+"）");}
            if(next<0)throw invalidBalance("现金余额不足（"+when+"）");
            return next;
        }
        private long subtract(long a,long b,String when){
            long next;
            try{next=Math.subtractExact(a,b);}catch(ArithmeticException error){throw invalidBalance("现金或金额溢出（"+when+"）");}
            if(next<0)throw invalidBalance("现金余额不足（"+when+"）");
            return next;
        }
    }

    private static final class Position {
        long quantity;
        BigDecimal averageCost;
    }

    // ---------- 输入解析与校验 ----------

    private record Draft(String txId,String type,String instrumentId,LocalDate tradeDate,Long quantity,Long priceFen,
                         long feeFen,long amountFen,String note,String hash){}

    private Draft parse(TransactionInput input){
        if(input==null||input.txId()==null||input.type()==null||input.tradeDate()==null)throw malformed();
        if(!UUID_TEXT.matcher(input.txId()).matches())throw malformed();
        if(!DATE.matcher(input.tradeDate()).matches())throw malformed();
        LocalDate tradeDate;
        try{tradeDate=LocalDate.parse(input.tradeDate());}catch(RuntimeException error){throw malformed();}
        if(tradeDate.isBefore(LocalDate.of(1990,1,1)))throw invalidInput("流水日期超出范围");
        if(!TYPES.contains(input.type()))throw invalidInput("不支持的流水类型");
        String type=input.type();
        String instrumentId=blankToNull(input.instrumentId());
        if(instrumentId!=null&&!INSTRUMENT.matcher(instrumentId).matches())throw invalidInput("股票代码须为 SH/SZ 加 6 位数字");
        Long quantity=input.quantity();
        if(quantity!=null&&(quantity>MAX_QUANTITY||quantity<-MAX_QUANTITY))throw invalidInput("数量超过上限");
        String priceText=blankToNull(input.price());
        String feeText=blankToNull(input.fee());
        String amountText=blankToNull(input.amount());
        String note=note(input.note());
        long feeFen=feeText==null?0:yuanToFen(feeText,false,MAX_AMOUNT_FEN,"费用");
        long amountFen;
        Long priceFen=null;
        String hashInstrument=instrumentId==null?"":instrumentId;
        Long hashQuantity=null;
        Long hashPrice=null;
        switch(type){
            case "BUY","SELL" -> {
                if(instrumentId==null)throw invalidInput("买卖流水必须填写股票代码");
                if(quantity==null||quantity<=0)throw invalidInput("买卖数量须为正整数");
                if(priceText==null)throw invalidInput("买卖流水必须填写成交价格");
                if(amountText!=null)throw invalidInput("买卖流水不接受金额字段");
                priceFen=yuanToFen(priceText,false,MAX_PRICE_FEN,"成交价格");
                if(priceFen<=0)throw invalidInput("成交价格须为正数");
                if(noteControl(note))throw invalidInput("备注包含不允许的控制字符");
                long gross=multiplyChecked(quantity,priceFen);
                long computed=type.equals("BUY")?-safeAdd(gross,feeFen):safeSubtract(gross,feeFen);
                ensureBound(computed);
                amountFen=computed;
                hashQuantity=quantity;hashPrice=priceFen;
            }
            case "DIVIDEND","FEE","DEPOSIT","WITHDRAW" -> {
                if(quantity!=null||priceText!=null||feeText!=null)throw invalidInput("该流水类型不接受数量、价格或费用字段");
                if(amountText==null)throw invalidInput("该流水类型必须填写金额");
                long parsed=yuanToFen(amountText,false,MAX_AMOUNT_FEN,"金额");
                if(parsed<=0)throw invalidInput("金额须为正数");
                String normalized=instrumentId;
                if(type.equals("DEPOSIT")||type.equals("WITHDRAW")){
                    if(normalized!=null)throw invalidInput("出入金流水不接受股票代码");
                }
                if(noteControl(note))throw invalidInput("备注包含不允许的控制字符");
                amountFen=switch(type){case "DIVIDEND","DEPOSIT" -> parsed;default -> -parsed;};
                hashInstrument=normalized==null?"":normalized;
            }
            case "CORRECTION" -> {
                if(priceText!=null||feeText!=null)throw invalidInput("更正流水不接受价格或费用字段");
                if(quantity==null&&amountText==null)throw invalidInput("更正流水须填写数量或金额");
                if(quantity!=null){
                    if(quantity==0)throw invalidInput("更正数量不能为 0");
                    if(instrumentId==null)throw invalidInput("更正数量必须填写股票代码");
                }
                long parsed=0;
                if(amountText!=null){
                    parsed=yuanToFen(amountText,true,MAX_AMOUNT_FEN,"金额");
                    if(parsed==0)throw invalidInput("更正金额不能为 0");
                }
                if(note.isEmpty())throw invalidInput("更正流水必须填写备注");
                if(noteControl(note))throw invalidInput("备注包含不允许的控制字符");
                amountFen=parsed;
                hashQuantity=quantity;
            }
            default -> throw invalidInput("不支持的流水类型");
        }
        if(type.equals("DIVIDEND")||type.equals("FEE")){
            if(noteControl(note))throw invalidInput("备注包含不允许的控制字符");
        }
        String txId=UUID.fromString(input.txId()).toString();
        String canonical=String.join("|",type,hashInstrument,tradeDate.toString(),
                hashQuantity==null?"":hashQuantity.toString(),hashPrice==null?"":hashPrice.toString(),
                Long.toString(feeFen),Long.toString(amountFen),note);
        String hash=sha256(canonical);
        return new Draft(txId,type,instrumentId,tradeDate,quantity,priceFen,feeFen,amountFen,note,hash);
    }

    private static String note(String raw){
        if(raw==null)return "";
        String trimmed=raw.strip();
        if(trimmed.codePointCount(0,trimmed.length())>200)throw invalidInput("备注不能超过 200 个字符");
        return trimmed;
    }
    private static boolean noteControl(String note){
        return note.codePoints().anyMatch(cp->Character.isISOControl(cp)&&cp!='\n');
    }
    private static String blankToNull(String value){return value==null||value.isBlank()?null:value.strip();}
    private static long yuanToFen(String text,boolean signed,long max,String field){
        if(text==null||!(signed?SIGNED_YUAN:UNSIGNED_YUAN).matcher(text).matches())throw invalidInput(field+"格式不正确");
        if(signed&&text.equals("-0"))throw invalidInput(field+"格式不正确");
        long fen;
        try{fen=new BigDecimal(text).movePointRight(2).setScale(0,RoundingMode.HALF_UP).longValueExact();}
        catch(ArithmeticException error){throw invalidInput(field+"超出范围");}
        if(Math.abs(fen)>max||(fen==Long.MIN_VALUE))throw invalidInput(field+"超出范围");
        if(!signed&&fen<0)throw invalidInput(field+"须为非负数");
        return fen;
    }
    private static long multiplyChecked(long a,long b){
        try{return Math.multiplyExact(a,b);}catch(ArithmeticException error){throw invalidInput("金额超出可计算范围");}
    }
    private static long safeAdd(long a,long b){
        try{return Math.addExact(a,b);}catch(ArithmeticException error){throw invalidInput("金额超出可计算范围");}
    }
    private static long safeSubtract(long a,long b){
        try{return Math.subtractExact(a,b);}catch(ArithmeticException error){throw invalidInput("金额超出可计算范围");}
    }
    private static void ensureBound(long amount){
        if(Math.abs(amount)>MAX_AMOUNT_FEN)throw invalidInput("单笔金额超过上限");
    }
    private static String sha256(String value){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}
        catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
    }

    private LocalDate today(){return clock.instant().atZone(SHANGHAI).toLocalDate();}

    private static BusinessException error(String code,String message,int status){return new BusinessException(code,message,HttpStatus.valueOf(status));}
    private static BusinessException malformed(){return error("VALIDATION_FAILED","组合流水请求格式不正确",400);}
    private static BusinessException invalidInput(String message){return error("PORTFOLIO_LEDGER_INPUT_INVALID",message,422);}
    private static BusinessException invalidBalance(String message){return error("PORTFOLIO_LEDGER_INVALID_BALANCE",message,422);}
}
