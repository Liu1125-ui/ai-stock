package com.aistock.prediction.marketuse;
import java.util.*;
/** Only market dependency clients copy these headers; never attach to MaaS. */
public final class MarketUseContext {
    private MarketUseContext(){}private static final ThreadLocal<Map<String,String>> CURRENT=new ThreadLocal<>();
    public static Map<String,String> headers(){var value=CURRENT.get();return value==null?Map.of():value;}
    public static Scope empty(){return new Scope(null);}
    public static Scope open(MarketUseClient.Request r,MarketUseClient.Receipt b){if(!"ACTIVE".equals(b.state())||!List.of(r.rawVersionId()).equals(b.versionIds()))throw MarketUseClient.invalid();return new Scope(Map.of("X-Market-Use-Bundle",b.bundleId(),"X-Market-Use-Owner","prediction","X-Market-Use-Purpose","STOCK_ANALYSIS","X-Market-Use-Operation",r.operationId(),"X-Market-Use-Generation",r.generation()));}
    public static final class Scope implements AutoCloseable {private final Map<String,String> previous;private boolean closed;private Scope(Map<String,String> next){previous=CURRENT.get();if(next==null)CURRENT.remove();else CURRENT.set(next);}public void close(){if(!closed){closed=true;if(previous==null)CURRENT.remove();else CURRENT.set(previous);}}}
}
