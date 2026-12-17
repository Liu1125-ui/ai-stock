package com.aistock.user.position;

import com.aistock.common.BusinessException;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import static com.aistock.user.position.PositionImportRecords.*;

@Repository
public class PositionImportRepository {
    record PositionRow(String positionId,String instrumentId,long quantity,BigDecimal averageCost,long revision){}
    record Snapshot(long revision,List<PositionRow> items){}
    record StoredReceipt(String hash,Receipt receipt){}
    private record Update(PositionRow current,Target target){}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate read,write;

    public PositionImportRepository(JdbcTemplate jdbc,PlatformTransactionManager manager){
        this.jdbc=jdbc;this.read=new TransactionTemplate(manager);this.write=new TransactionTemplate(manager);
        read.setReadOnly(true);read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        read.setTimeout(10);write.setTimeout(20);
    }

    public Snapshot snapshot(UUID owner){
        return read.execute(status->{
            long revision=jdbc.query("select revision from position_book where user_id=?",(row,index)->row.getLong(1),owner.toString()).stream().findFirst().orElse(0L);
            return new Snapshot(revision,positions(owner));
        });
    }

    public Receipt operation(UUID owner,UUID requestId){
        StoredReceipt saved=findReceipt(owner,requestId);
        if(saved==null)throw PositionRepository.error("RESOURCE_NOT_FOUND","未找到已保存的持仓导入",404);
        return saved.receipt();
    }

    StoredReceipt findReceipt(UUID owner,UUID requestId){
        return jdbc.query("""
                select payload_hash,request_id,state,message,expected_book_revision,previous_book_revision,book_revision,
                    created_count,updated_count,unchanged_count,retained_count,created_at
                from position_import_operation where user_id=? and request_id=?
                """,(row,index)->new StoredReceipt(row.getString("payload_hash"),new Receipt(
                UUID.fromString(row.getString("request_id")),row.getString("state"),row.getString("message"),
                Long.toString(row.getLong("expected_book_revision")),Long.toString(row.getLong("previous_book_revision")),
                Long.toString(row.getLong("book_revision")),row.getInt("created_count"),row.getInt("updated_count"),
                row.getInt("unchanged_count"),row.getInt("retained_count"),row.getTimestamp("created_at").toInstant())),
                owner.toString(),requestId.toString()).stream().findFirst().orElse(null);
    }

    Receipt apply(UUID owner,UUID requestId,long expectedRevision,List<Target> targets,String hash,Instant now,int maxItems){
        return write.execute(status->{
            Timestamp at=Timestamp.from(now);
            Instant createdAt=at.toInstant();
            jdbc.update("insert into position_book(user_id,revision,updated_at) values(?,0,?) on duplicate key update user_id=user_id",owner.toString(),at);
            Long current=jdbc.queryForObject("select revision from position_book where user_id=? for update",Long.class,owner.toString());
            StoredReceipt saved=findReceipt(owner,requestId);
            if(saved!=null){
                if(!saved.hash().equals(hash))throw conflict();
                return saved.receipt();
            }
            if(current==null||current!=expectedRevision)throw bookConflict();
            List<PositionRow> existing=positions(owner);
            Map<String,PositionRow> byInstrument=new LinkedHashMap<>();
            for(PositionRow row:existing)byInstrument.put(row.instrumentId(),row);
            Set<String> targetCodes=new LinkedHashSet<>();
            for(Target target:targets)targetCodes.add(target.instrumentId());
            List<Target> creates=new ArrayList<>();
            List<Update> updates=new ArrayList<>();
            int unchanged=0;
            for(Target target:targets){
                PositionRow row=byInstrument.get(target.instrumentId());
                if(row==null){creates.add(target);continue;}
                if(row.quantity()==target.quantity()&&row.averageCost().compareTo(target.averageCost())==0){unchanged++;continue;}
                if(row.revision()==Long.MAX_VALUE)throw versionExhausted();
                updates.add(new Update(row,target));
            }
            int retained=0;
            for(PositionRow row:existing)if(!targetCodes.contains(row.instrumentId()))retained++;
            if(existing.size()+creates.size()>maxItems)throw limitReached();
            boolean changed=!creates.isEmpty()||!updates.isEmpty();
            long nextBookRevision=current;
            if(changed){
                if(current==Long.MAX_VALUE)throw versionExhausted();
                for(Target target:creates){
                    jdbc.update("""
                            insert into `position`(position_id,user_id,instrument_id,quantity,average_cost,revision,created_at,updated_at)
                            values(?,?,?,?,?,1,?,?)
                            """,UUID.randomUUID().toString(),owner.toString(),target.instrumentId(),target.quantity(),target.averageCost(),at,at);
                }
                for(Update update:updates){
                    int rows=jdbc.update("""
                            update `position` set quantity=?,average_cost=?,revision=?,updated_at=?
                            where user_id=? and position_id=? and revision=?
                            """,update.target().quantity(),update.target().averageCost(),update.current().revision()+1,at,
                            owner.toString(),update.current().positionId(),update.current().revision());
                    if(rows!=1)throw revisionConflict();
                }
                nextBookRevision=current+1;
                jdbc.update("update position_book set revision=?,updated_at=? where user_id=?",nextBookRevision,at,owner.toString());
            }
            String state=changed?"IMPORTED":"UNCHANGED";
            String message=changed?"持仓导入已保存":"导入内容与当前持仓一致，无需修改";
            Receipt receipt=new Receipt(requestId,state,message,Long.toString(expectedRevision),Long.toString(current),
                    Long.toString(nextBookRevision),creates.size(),updates.size(),unchanged,retained,createdAt);
            jdbc.update("""
                    insert into position_import_operation(user_id,request_id,payload_hash,state,message,expected_book_revision,
                        previous_book_revision,book_revision,created_count,updated_count,unchanged_count,retained_count,created_at)
                    values(?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """,owner.toString(),requestId.toString(),hash,state,message,expectedRevision,current,nextBookRevision,
                    creates.size(),updates.size(),unchanged,retained,at);
            return receipt;
        });
    }

    private List<PositionRow> positions(UUID owner){
        return jdbc.query("""
                select position_id,instrument_id,quantity,average_cost,revision from `position`
                where user_id=? order by instrument_id
                """,(row,index)->new PositionRow(row.getString("position_id"),row.getString("instrument_id"),
                row.getLong("quantity"),row.getBigDecimal("average_cost"),row.getLong("revision")),owner.toString());
    }
    private static BusinessException conflict(){return PositionRepository.error("POSITION_REQUEST_CONFLICT","请求编号已用于不同导入，请重新核对",409);}
    private static BusinessException bookConflict(){return PositionRepository.error("POSITION_IMPORT_CONFLICT","持仓已发生变化，请重新读取并预检",409);}
    private static BusinessException revisionConflict(){return PositionRepository.error("POSITION_REVISION_CONFLICT","持仓已改变，请重新读取并预检",409);}
    private static BusinessException versionExhausted(){return PositionRepository.error("POSITION_VERSION_EXHAUSTED","持仓版本已达上限，请联系管理员",409);}
    private static BusinessException limitReached(){return PositionRepository.error("POSITION_LIMIT_REACHED","持仓条数已达上限，导入未保存",422);}
}
