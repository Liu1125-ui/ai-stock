package com.aistock.user.watchlist;

import com.aistock.common.BusinessException;
import com.aistock.user.registration.RateLimitService;
import com.aistock.user.session.Identity;
import feign.FeignException;
import java.time.Clock;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class MarketViewPreparation {
    private static final Set<String> EXISTING_STATES = Set.of("PREPARING", "RETRYING", "COMPLETED",
            "SOURCE_UNAVAILABLE", "FAILED", "MODEL_UNAVAILABLE", "INSUFFICIENT_HISTORY", "CALENDAR_UNAVAILABLE");

    private final MarketIdentityClient instruments;
    private final WatchlistMarketScheduler scheduler;
    private final RateLimitService limits;
    private final Clock clock;
    private final String token;
    private final boolean enabled;

    public MarketViewPreparation(MarketIdentityClient instruments, WatchlistMarketScheduler scheduler,
            RateLimitService limits, Clock clock, @Value("${aistock.internal.token:}") String token,
            @Value("${aistock.watchlist.market-preparation-enabled:false}") boolean enabled) {
        this.instruments = instruments;
        this.scheduler = scheduler;
        this.limits = limits;
        this.clock = clock;
        this.token = token;
        this.enabled = enabled;
    }

    public String prepare(Identity owner, String instrumentId) {
        if (instrumentId == null || !instrumentId.matches("(?:SH|SZ)[0-9]{6}")) {
            throw new BusinessException("VALIDATION_FAILED", "只支持沪深股票自动补齐日线", HttpStatus.BAD_REQUEST);
        }
        if (!enabled || token.isBlank()) return "STATUS_UNAVAILABLE";

        try {
            var listing = instruments.get(instrumentId, token);
            var item = listing != null && "OK".equals(listing.code()) ? listing.data() : null;
            if (item == null || item.demoOnly() || !instrumentId.equals(item.instrumentId())) throw missing();
            var existing = scheduler.dailyPreparation(instrumentId, token);
            if (existing == null || !"OK".equals(existing.code()) || existing.data() == null) {
                return "STATUS_UNAVAILABLE";
            }
            var state = existing.data().get(instrumentId);
            if (state != null && !"PREPARING".equals(state)) return EXISTING_STATES.contains(state) ? state : "STATUS_UNAVAILABLE";

            var now = clock.instant();
            var target = WatchlistMarketQueue.targetDate(now);
            if (state == null) limits.reserveMarketPreparation(owner.userId().toString(), now);
            var key = "daily-" + instrumentId + "-" + target;
            var reply = scheduler.submit(new WatchlistMarketScheduler.Job(instrumentId, target, key, "VIEW"), token);
            if (reply == null || !"OK".equals(reply.code()) || reply.data() == null ||
                    !instrumentId.equals(reply.data().path("instrumentId").asText()) ||
                    !target.toString().equals(reply.data().path("targetDate").asText())) {
                return "STATUS_UNAVAILABLE";
            }
            return "PREPARING";
        } catch (FeignException failure) {
            if (failure.status() == 404) throw missing();
            return "STATUS_UNAVAILABLE";
        }
    }

    private BusinessException missing() {
        return new BusinessException("RESOURCE_NOT_FOUND", "证券不存在", HttpStatus.NOT_FOUND);
    }
}
