package com.aistock.market.quotation;

import java.time.*;
import java.util.*;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
public class FutuDaily {
    private final ExpandedDailyStore store;
    private final Clock clock;
    private final String token;
    private final HkWatchClient watch;
    private final String serviceToken;
    FutuDaily(ExpandedDailyStore store,Clock clock,String token){
        this(store,clock,token,null,"");
    }
    @org.springframework.beans.factory.annotation.Autowired

    public FutuDaily(ExpandedDailyStore store, Clock clock,
                     @Value("${aistock.market.live-pilot-token:}") String token, HkWatchClient watch, @Value("${aistock.internal.token:}") String serviceToken) {
        this.store = store;
        this.clock = clock;
        this.token = token; this.watch=watch; this.serviceToken=serviceToken;
    }

    record Batch(String id, String basis, LocalDate through, List<RawBar> bars) {}

    record Plan(LocalDate through, List<String> pending) {}
    private static final List<String> IDS=List.of("HK00700","HK09988");
    static LocalDate cutoff(Clock clock){
        var now=ZonedDateTime.now(clock.withZone(ZoneId.of("Asia/Hong_Kong")));
        return now.toLocalDate().minusDays(now.getHour()<21?1:0);
    }
    static LocalDate target(LocalDate end){
        return HongKongSessions.through(end).stream().filter(TradingDay::open)
            .map(TradingDay::date).max(LocalDate::compareTo).orElse(null);
    }
    private boolean authorized(String supplied){
        return !token.isBlank() && supplied!=null && MessageDigest.isEqual(
                token.getBytes(StandardCharsets.UTF_8),supplied.getBytes(StandardCharsets.UTF_8));
    }
    private Set<String> scope(){
        var ids=new LinkedHashSet<>(IDS);
        if(watch!=null){
            var response=watch.codes(serviceToken);
            if(response==null||!"OK".equals(response.code())||response.data()==null)
                throw new com.aistock.common.BusinessException("SOURCE_UNAVAILABLE","自选范围暂不可用",org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE);
            for(String id:response.data())if(id.matches("HK[0-9]{5}"))ids.add(id);
        }
        return ids;
    }
    static void excludePreListing(Set<LocalDate> dates,LocalDate end,LocalDate ipo){
        if(ipo!=null&&!ipo.isAfter(end))end.minusDays(29).datesUntil(end.plusDays(1))
            .filter(d->d.isBefore(ipo)).forEach(dates::add);
    }
    private boolean complete(List<RawBar> bars,LocalDate end,LocalDate ipo){
        var dates=new HashSet<LocalDate>();
        for(var bar:bars)dates.add(bar.date());
        excludePreListing(dates,end,ipo);
        return "FRESH".equals(MarketQueryService.checkRecent(dates,HongKongSessions.through(end),end).state());
    }
    @GetMapping("/internal/v1/realtime/hk-daily/plan")
    ResponseEntity<Plan> plan(@RequestHeader(value="X-Quote-Token",required=false) String supplied){
        if(!authorized(supplied))return ResponseEntity.status(403).build();
        var end=cutoff(clock);
        var day=target(end);
        if(day==null)return ResponseEntity.status(503).build();
        var pending=scope().stream().filter(id->{
            var ipo=IDS.contains(id)?null:store.hkListed(id);
            if(!IDS.contains(id)&&(ipo==null||ipo.isAfter(day)))return false;
            var snapshot=store.snapshot(id,null);
            return snapshot==null||!complete(snapshot.bars(),end,ipo);
        }).toList();
        return ResponseEntity.ok(new Plan(day,pending));
    }
    @PostMapping("/internal/v1/realtime/hk-daily")
    ResponseEntity<Void> publish(@RequestHeader(value="X-Quote-Token", required=false) String supplied,
                                 @RequestBody Batch batch) {
        if(!authorized(supplied))return ResponseEntity.status(403).build();
        var end=cutoff(clock);
        var day=target(end);
        if(day==null)return ResponseEntity.status(503).build();
        var ipo=batch.id()==null||IDS.contains(batch.id())?null:store.hkListed(batch.id());
        boolean recent=ipo!=null&&ipo.isAfter(day.minusDays(395));
        if(batch.id()==null||(!IDS.contains(batch.id())&&(ipo==null||!scope().contains(batch.id())))||!"RAW".equals(batch.basis())||!day.equals(batch.through())
                ||!ExpandedDailyRefresh.valid(batch.bars(),recent?ipo:day.minusDays(395),day,recent?1:200)
                ||!day.equals(batch.bars().get(batch.bars().size()-1).date())||!complete(batch.bars(),end,ipo))
            return ResponseEntity.badRequest().build();
        var at=clock.instant();
        return store.publish(batch.id(),batch.bars(),at,at,"futu-opend")
                ? ResponseEntity.noContent().build() : ResponseEntity.status(409).build();
    }
}