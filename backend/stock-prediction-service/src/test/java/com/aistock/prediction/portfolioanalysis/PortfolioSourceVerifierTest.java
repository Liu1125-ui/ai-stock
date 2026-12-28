package com.aistock.prediction.portfolioanalysis;
import org.junit.jupiter.api.Test;import static org.junit.jupiter.api.Assertions.*;import java.util.*;import com.aistock.common.BusinessException;
import static com.aistock.prediction.portfolioanalysis.PortfolioRecords.*;import static com.aistock.prediction.portfolioanalysis.PortfolioTestEvidence.*;
class PortfolioSourceVerifierTest {
 @Test void ledgerVersionsMustMatchEveryPosition(){
  for(String version:List.of("0","1","21")){
   var rows=normal().items().stream().map(i->new PositionItem(i.positionId(),i.instrumentId(),i.quantity(),i.averageCost(),version)).toList();
   verifier.verify(new PositionSnapshot(OWNER,"stock-user-service","L"+version,rows),prices(),OWNER,DATE);
   for(String bad:List.of("L00","L","LL1","L-1","L22","L9223372036854775808"))
    assertThrows(BusinessException.class,()->verifier.verifySnapshot(new PositionSnapshot(OWNER,"stock-user-service",bad,rows),OWNER));
   if(version.equals("0"))assertThrows(BusinessException.class,()->verifier.verifySnapshot(new PositionSnapshot(OWNER,"stock-user-service","2",rows),OWNER));
  }
 }
 final PortfolioSourceVerifier verifier=new PortfolioSourceVerifier();
 @Test void exactOwnedSourceAndCompleteSetAreRequired(){assertDoesNotThrow(()->verifier.verify(normal(),prices(),OWNER,DATE));assertThrows(BusinessException.class,()->verifier.verify(normal(),prices(),UUID.randomUUID(),DATE));assertThrows(BusinessException.class,()->verifier.verify(normal(),batch(quote("SH600030","25",DATE)),OWNER,DATE));assertThrows(BusinessException.class,()->verifier.verify(normal(),batch(quote("SH600030","25",DATE),quote("SH600030","25",DATE)),OWNER,DATE));assertThrows(BusinessException.class,()->verifier.verify(new PositionSnapshot(OWNER,"foreign","2",normal().items()),prices(),OWNER,DATE));}
 @Test void invalidDecimalsDatesVersionsAndDuplicatePositionsAreRejected(){for(String price:new String[]{"0","-1","1e2","NaN","1.0000001"})assertThrows(BusinessException.class,()->verifier.verify(snapshot(position("SH600030","1","1")),batch(quote("SH600030",price,DATE)),OWNER,DATE));assertThrows(BusinessException.class,()->verifier.verify(snapshot(position("SH600030","1","1")),batch(quote("SH600030","1",DATE.plusDays(1))),OWNER,DATE));assertThrows(BusinessException.class,()->verifier.verify(snapshot(position("SH600030","1","1"),position("SH600030","1","1")),prices(),OWNER,DATE));assertThrows(BusinessException.class,()->verifier.verify(snapshot(position("SH600030","1.0","1")),batch(quote("SH600030","1",DATE)),OWNER,DATE));}
 @Test void unavailableMustHaveReasonAndCannotContainInventedPrice(){var q=new Quote("SH600030","UNAVAILABLE",null,"0",null,null,null,"baostock","RAW","UNKNOWN",null,null,null,false);assertThrows(BusinessException.class,()->verifier.verify(snapshot(position("SH600030","1","1")),batch(q),OWNER,DATE));var wrong=new Quote("SH600030","AVAILABLE",null,"1",DATE,UUID.randomUUID(),"a".repeat(64),"tushare","QFQ","FRESH",null,null,null,false);assertThrows(BusinessException.class,()->verifier.verify(snapshot(position("SH600030","1","1")),batch(wrong),OWNER,DATE));}
}
