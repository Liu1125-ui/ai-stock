package com.aistock.prediction.marketuse;
import org.springframework.scheduling.annotation.Scheduled;
/** Bounded recovery only; unknown registration never starts a new calculation or POST. */
public final class MarketUseRecovery {
 private final MarketUseOwnerService owner;private final boolean enabled;public MarketUseRecovery(MarketUseOwnerService owner,boolean enabled){this.owner=owner;this.enabled=enabled;}
 @Scheduled(fixedDelayString="${aistock.market-use.recovery-delay-ms:60000}",initialDelayString="${aistock.market-use.recovery-delay-ms:60000}") public void recover(){if(enabled)owner.recoverBatch();}
}
