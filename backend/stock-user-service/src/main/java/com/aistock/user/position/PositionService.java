package com.aistock.user.position;
import java.time.Clock;import java.math.BigDecimal;import java.nio.charset.StandardCharsets;import java.time.Instant;import java.util.UUID;
import com.aistock.user.session.Identity;import com.aistock.user.watchlist.MarketIdentityClient;import com.aistock.common.ApiResponse;
import org.springframework.stereotype.Service;import org.springframework.beans.factory.annotation.Value;import org.springframework.beans.factory.annotation.Autowired;
import com.aistock.user.portfolio.PortfolioLedgerService;
import static com.aistock.user.position.PositionRecords.*;
@Service public class PositionService {
 private final PositionRepository repo;private final MarketIdentityClient market;private final String token;private final Clock clock;private final long maxQuantity;private final BigDecimal maxCost;private final PortfolioLedgerService ledger;
 public PositionService(PositionRepository repo,MarketIdentityClient market,@Value("${aistock.internal.token:}")String token,Clock clock,@Value("${aistock.positions.max-quantity:1000000000}")long maxQuantity,@Value("${aistock.positions.max-average-cost:1000000}")BigDecimal maxCost){this(repo,market,token,clock,maxQuantity,maxCost,null);}
 @Autowired public PositionService(PositionRepository repo,MarketIdentityClient market,@Value("${aistock.internal.token:}")String token,Clock clock,@Value("${aistock.positions.max-quantity:1000000000}")long maxQuantity,@Value("${aistock.positions.max-average-cost:1000000}")BigDecimal maxCost,PortfolioLedgerService ledger){if(maxQuantity<1||maxCost.signum()<0)throw new IllegalArgumentException("Invalid position limits");this.repo=repo;this.market=market;this.token=token;this.clock=clock;this.maxQuantity=maxQuantity;this.maxCost=maxCost;this.ledger=ledger;}
 public PositionBook list(Identity owner){
  if(ledger!=null&&ledger.active(owner.userId()))return ledgerBook(owner.userId());
  return repo.list(owner.userId());
 }
 /** 账本启用后，当前持仓唯一口径为“期初快照 + 流水推导”，不再返回手工持仓，避免重复计入。 */
 private PositionBook ledgerBook(UUID userId){
  var state=ledger.state(userId);Instant at=Instant.parse(state.openedAt());
  var items=state.positions().stream().map(p->new PositionView(
      UUID.nameUUIDFromBytes(("portfolio-ledger:"+userId+":"+p.instrumentId()).getBytes(StandardCharsets.UTF_8)).toString(),
      p.instrumentId(),Long.toString(p.quantity()),p.averageCost(),Long.toString(state.revision()),at,at)).toList();
  return new PositionBook("L"+state.revision(),items);
 }
 public PositionReceipt operation(Identity owner,UUID request){return repo.operation(owner.userId(),request);}
 public PositionReceipt apply(Identity owner,PositionMutation input){
  if(ledger!=null&&ledger.active(owner.userId()))throw PositionRepository.error("PORTFOLIO_LEDGER_ACTIVE","组合账本已启用，手工持仓仅作为期初记录，请通过组合流水调整",409);
  String hash=PositionRules.hash(input);var saved=repo.findReceipt(owner.userId(),input.requestId());if(saved!=null)return repo.replay(saved,hash);
  if(!input.action().equals("DELETE")){PositionRules.quantity(input.quantity(),maxQuantity);PositionRules.cost(input.averageCost(),maxCost);}
  if(input.action().equals("CREATE")){
   ApiResponse<MarketIdentityClient.InstrumentView> response;
   try{if(token.isBlank())throw new IllegalStateException("missing service configuration");response=market.get(input.instrumentId(),token);}catch(feign.FeignException e){if(e.status()==404)throw PositionRepository.error("RESOURCE_NOT_FOUND","证券不存在",404);throw unavailable();}catch(RuntimeException e){throw unavailable();}
   var item=response!=null&&"OK".equals(response.code())?response.data():null;
   if(item==null||item.demoOnly()||!input.instrumentId().equals(item.instrumentId())||!"stock-market-service".equals(item.sourceService()))throw PositionRepository.error("RESOURCE_NOT_FOUND","证券不存在或未核验",404);
  }
  return repo.apply(owner.userId(),input,hash,clock.instant());
 }
 private com.aistock.common.BusinessException unavailable(){return PositionRepository.error("MARKET_SERVICE_UNAVAILABLE","行情身份服务暂不可用，原持仓仍可维护",503);}
}
