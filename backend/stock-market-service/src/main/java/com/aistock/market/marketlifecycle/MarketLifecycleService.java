package com.aistock.market.marketlifecycle;

import com.aistock.common.marketlifecycle.*;
import com.aistock.common.marketlifecycle.MarketUseRecords.*;
import java.time.Clock;
import java.util.*;
import java.util.function.BooleanSupplier;
import org.springframework.jdbc.core.JdbcTemplate;
import static com.aistock.market.marketlifecycle.MarketLifecycleRecords.*;

/** Internal application service; no controller/worker is registered in Task2. */
public final class MarketLifecycleService {
    private final MarketLifecycleStore db;
    private final MarketUseRepository uses;
    private final MarketLifecycleRepository lifecycle;
    private final BooleanSupplier commandsReady;
    public MarketLifecycleService(JdbcTemplate jdbc,Clock clock,BooleanSupplier commandsReady) {
        db=new MarketLifecycleStore(jdbc,clock);uses=new MarketUseRepository(db);lifecycle=new MarketLifecycleRepository(db);this.commandsReady=Objects.requireNonNull(commandsReady);
    }
    public Bundle acquire(UseIdentity identity,Selector selector){return uses.acquire(identity,selector);}
    public Bundle binding(String bundleId,UseIdentity identity){return uses.binding(bundleId,identity);}
    public Snapshot snapshot(String stock,String version){return lifecycle.snapshot(stock,version);}
    public Receipt action(String stock,String version,String actor,Command command){return lifecycle.action(stock,version,actor,command,commandsReady);}
    public Receipt operation(String stock,String version,String actor,String operation){return lifecycle.operation(stock,version,actor,operation);}
    public History history(String stock,String version,String cursor,int size){return lifecycle.history(stock,version,cursor,size);}

    /** Caller must be the fixed authenticated owner-proof client, never a browser-supplied proof. */
    public void releaseVerified(String bundleId,TerminalProof proof) {
        MarketLifecycleContract.id(bundleId);
        if(proof==null)throw MarketLifecycleContract.invalid();MarketLifecycleContract.identity(proof.identity());
        if(!Set.of("SUCCEEDED","FAILED","CANCELLED").contains(proof.state()==null?"":proof.state())||proof.terminalAt()==null||proof.terminalAt().isAfter(db.clock.instant()))throw mismatch();
        MarketLifecycleContract.generation(proof.fencingRevision());MarketLifecycleContract.id(proof.resultIdentity());
        var versions=MarketLifecycleContract.versionSet(proof.versionIds());
        var hash=MarketLifecycleStore.digest(MarketLifecycleStore.json(List.of(proof.identity(),proof.state(),proof.terminalAt().toString(),proof.fencingRevision(),proof.resultIdentity(),versions)));
        var initial=uses.binding(bundleId,proof.identity());
        if(!initial.versionIds().equals(versions))throw mismatch();
        db.write(()->{
            db.guard("USE",MarketLifecycleStore.useGuardIdentity(proof.identity()));
            var bundle=uses.bundle(bundleId,true);
            if(!bundle.identity().equals(proof.identity())||!bundle.versionIds().equals(versions))throw mismatch();
            if("RELEASED".equals(bundle.state())) {
                var prior=db.jdbc.queryForObject("select terminal_proof_hash from market_version_use_bundle where bundle_id=?",String.class,bundleId);
                if(!hash.equals(prior))throw mismatch();return null;
            }
            if(!"ACTIVE".equals(bundle.state()))throw MarketLifecycleStore.unavailable();
            db.lockVersions(versions);var states=new TreeMap<String,State>();for(var version:versions)states.put(version,db.state(version));
            uses.verifyUses(bundle);
            db.jdbc.update("update market_version_use set state='RELEASED',released_at=?,terminal_proof_hash=? where bundle_id=? and state='ACTIVE'",db.now(),hash,bundleId);
            for(var version:versions) {
                var state=states.get(version);
                if(state.useState()==UseState.DRAINING)lifecycle.finishDrain(version,state,db.active(version));
            }
            db.jdbc.update("update market_version_use_bundle set state='RELEASED',released_at=?,terminal_proof_hash=? where bundle_id=? and state='ACTIVE'",db.now(),hash,bundleId);
            return null;
        });
    }
    private static com.aistock.common.BusinessException mismatch(){return MarketLifecycleStore.conflict("MARKET_USE_PROOF_MISMATCH");}
}
