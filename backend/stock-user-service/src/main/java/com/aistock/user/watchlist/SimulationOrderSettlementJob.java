package com.aistock.user.watchlist;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 模拟委托到期结算定时任务；开关或结算开关关闭时不执行。 */
@Component
public class SimulationOrderSettlementJob {
 private static final Logger log=LoggerFactory.getLogger(SimulationOrderSettlementJob.class);
 private final SimulationOrders orders;
 private final boolean active;
 public SimulationOrderSettlementJob(SimulationOrders orders,@Value("${aistock.simulation.orders.auto-settle-enabled:true}")boolean active){
  this.orders=orders;this.active=active;
 }
 @Scheduled(fixedDelayString="${aistock.simulation.orders.intraday-poll-ms:5000}",initialDelay=5000)
 public void pollIntraday(){
  if(!active)return;
  try{orders.pollIntradayOrders();}catch(RuntimeException error){log.warn("Intraday simulation poll failed: {}",error.getClass().getSimpleName());}
 }
 @Scheduled(fixedDelayString="${aistock.simulation.orders.settle-poll-ms:60000}",initialDelayString="${aistock.simulation.orders.settle-initial-delay-ms:60000}")
 public void poll(){
  if(!active)return;
  try{orders.settleAllDue();}catch(RuntimeException error){log.warn("Simulation order settlement poll failed: {}",error.getClass().getSimpleName());}
 }
}
