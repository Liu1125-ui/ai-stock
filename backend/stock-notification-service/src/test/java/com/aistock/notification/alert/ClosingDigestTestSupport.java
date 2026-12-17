package com.aistock.notification.alert;

import com.aistock.notification.alertmail.AlertMailTransport;
import com.aistock.notification.alertmail.SmtpAlertMailTransport;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSenderImpl;

/** 34/35 集成测试支持：隔离的 HTTP 内部服务替身、本地 SMTP 接收器与 H2 兼容表结构。 */
final class ClosingDigestTestSupport {
 static final Instant NOW = Instant.parse("2026-12-15T12:30:00Z");
 static final Instant NEXT_DAY = Instant.parse("2026-12-16T12:30:00Z");
 static final String TOKEN = "fixture-token";
 static final String DAY = "2026-12-15";
 static final String EMAIL = "sink@closing.local";
 static final String VERIFICATION_AVAILABLE = "{\"count\":3,\"fullCount\":1,\"partialCount\":2,\"unverifiedCount\":1}";
 static final String SIMULATION_AVAILABLE = "{\"state\":\"AVAILABLE\",\"equityFen\":101000,\"cashFen\":51000,\"marketValueFen\":50000,\"returnPercent\":1.0,\"realizedFen\":500,\"netFlowFen\":0,\"reason\":\"\"}";
 static final ObjectMapper MAPPER = new ObjectMapper();
 private ClosingDigestTestSupport() {}

 static JdbcTemplate h2Database() {
  var name = "closing_" + UUID.randomUUID().toString().replace("-", "");
  var jdbc = new JdbcTemplate(new org.springframework.jdbc.datasource.DriverManagerDataSource(
      "jdbc:h2:mem:" + name + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", ""));
  jdbc.execute("""
      CREATE TABLE closing_preference(owner_id VARCHAR(36) PRIMARY KEY,enabled BOOLEAN NOT NULL,mail BOOLEAN NOT NULL,
        simulation BOOLEAN NOT NULL DEFAULT FALSE,verification BOOLEAN NOT NULL DEFAULT TRUE,revision VARCHAR(36) NOT NULL,
        next_check TIMESTAMP(3) NOT NULL,last_state VARCHAR(24) NOT NULL)
      """);
  jdbc.execute("""
      CREATE TABLE closing_digest(owner_id VARCHAR(36) NOT NULL,trade_day DATE NOT NULL,body CLOB NOT NULL,updated_at TIMESTAMP(3) NOT NULL,
        delivery VARCHAR(20) NOT NULL DEFAULT 'NONE',covered INT,total INT,up_count INT,down_count INT,flat_count INT,alerts INT,
        verification_state VARCHAR(24),verified_points INT,verified_full INT,verified_partial INT,verified_unverified INT,
        simulation_state VARCHAR(24),simulation_reason VARCHAR(200),simulation_equity_fen BIGINT,
        simulation_return_percent DECIMAL(18,6),simulation_realized_fen BIGINT,simulation_net_flow_fen BIGINT,
        PRIMARY KEY(owner_id,trade_day))
      """);
  jdbc.execute("CREATE TABLE alert_trigger(trigger_id VARCHAR(36) PRIMARY KEY,owner_id VARCHAR(36) NOT NULL,trade_date DATE NOT NULL)");
  return jdbc;
 }

 static CloseDigest digest(JdbcTemplate jdbc, Portal portal, AlertMailTransport transport, Clock clock) {
  return new CloseDigest(jdbc, new AlertRemoteHttp(portal.base(), TOKEN), new AlertMailAccountClient(portal.base(), TOKEN, clock), transport, clock);
 }

 static Clock fixed(Instant at) {
  return Clock.fixed(at, ZoneOffset.UTC);
 }

 /** 强制所有偏好到期，模拟下一次依赖重复 tick 的调度扫描。 */
 static void due(JdbcTemplate jdbc, Instant at) {
  jdbc.update("UPDATE closing_preference SET next_check=?", Timestamp.from(at.minusSeconds(1)));
 }

 static SmtpAlertMailTransport smtpTransport(SmtpSink sink) {
  var sender = new JavaMailSenderImpl();
  sender.setHost("127.0.0.1");
  sender.setPort(sink.port());
  sender.setDefaultEncoding("UTF-8");
  return new SmtpAlertMailTransport(sender, EMAIL, true);
 }

 /** 本地隔离 SMTP 接收器：只统计真正完成 DATA 并收到 250 的邮件。 */
 static final class SmtpSink implements AutoCloseable {
  private final ServerSocket server;
  private final Thread thread;
  private final AtomicInteger accepted = new AtomicInteger();
  private final List<String> recipients = Collections.synchronizedList(new ArrayList<>());
  private volatile boolean running = true;

  SmtpSink() throws IOException {
   server = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"));
   thread = new Thread(this::serve, "closing-smtp-sink");
   thread.setDaemon(true);
   thread.start();
  }

  int port() { return server.getLocalPort(); }
  int accepted() { return accepted.get(); }
  List<String> recipients() { return List.copyOf(recipients); }

  private void serve() {
   while (running) {
    try (var client = server.accept()) {
     handle(client);
    } catch (IOException stopped) {
     if (!running) return;
    }
   }
  }

  private void handle(Socket client) throws IOException {
   // Spring 的 JavaMailSenderImpl 在发送前调用 MimeMessage.saveChanges() 生成本机 Message-ID，
   // 本机反向解析可能耗时数秒；接收器超时需覆盖该延迟而不是误判为投递失败。
   client.setSoTimeout(30000);
   var reader = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8));
   var writer = new PrintWriter(new OutputStreamWriter(client.getOutputStream(), StandardCharsets.UTF_8), true);
   writer.print("220 closing-sink.local ESMTP\r\n");
   writer.flush();
   String line;
   boolean data = false;
   while ((line = reader.readLine()) != null) {
    if (data) {
     if (line.equals(".")) {
      data = false;
      accepted.incrementAndGet();
      writer.print("250 2.0.0 queued\r\n");
      writer.flush();
     }
     continue;
    }
    String upper = line.toUpperCase(Locale.ROOT);
    if (upper.startsWith("EHLO") || upper.startsWith("HELO")) {
     writer.print("250-closing-sink.local\r\n250 8BITMIME\r\n");
    } else if (upper.startsWith("RCPT TO:")) {
     recipients.add(line.substring(line.indexOf(':') + 1).trim());
     writer.print("250 2.1.5 ok\r\n");
    } else if (upper.equals("DATA")) {
     data = true;
     writer.print("354 end with .\r\n");
    } else if (upper.equals("QUIT")) {
     writer.print("221 bye\r\n");
     writer.flush();
     return;
    } else {
     writer.print("250 2.0.0 ok\r\n");
    }
    writer.flush();
   }
  }

  @Override public void close() {
   running = false;
   try { server.close(); } catch (IOException ignored) {}
   thread.interrupt();
  }
 }

 /** 内部 HTTP 服务替身：按契约返回自选、收盘涨跌、核验、模拟与账号上下文。 */
 static final class Portal implements AutoCloseable {
  private final HttpServer server;
  volatile List<String> watchlist = List.of("SH600030", "SH600519");
  volatile int up = 1, down = 1, flat = 0;
  volatile int marketStatus = 200;
  volatile String verification = VERIFICATION_AVAILABLE;
  volatile int verificationStatus = 200;
  volatile String simulation = SIMULATION_AVAILABLE;
  volatile int simulationStatus = 200;
  volatile String accountStatus = "ENABLED";
  volatile boolean emailVerified = true;
  volatile long revision = 1;
  volatile Instant checkedAt = NOW;
  final List<String> requests = Collections.synchronizedList(new ArrayList<>());
  final AtomicInteger predictionCalls = new AtomicInteger();
  final AtomicInteger simulationCalls = new AtomicInteger();

  Portal() throws IOException {
   server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
   server.createContext("/", this::handle);
   server.start();
  }

  String base() { return "http://127.0.0.1:" + server.getAddress().getPort(); }

  int requestsMatching(String part) {
   synchronized (requests) {
    return (int) requests.stream().filter(path -> path.contains(part)).count();
   }
  }

  private void handle(HttpExchange exchange) throws IOException {
   try {
    String path = exchange.getRequestURI().getPath();
    requests.add(path);
    int status = 200;
    String data;
    if (path.endsWith("/closing-watchlist")) {
     data = "{\"ids\":" + watchlistJson() + "}";
    } else if (path.endsWith("/closing-simulation")) {
     simulationCalls.incrementAndGet();
     status = simulationStatus;
     data = simulation;
    } else if (path.endsWith("/alert-context")) {
     data = account(owner(path), false);
    } else if (path.endsWith("/alert-mail-target")) {
     data = account(owner(path), true);
    } else if (path.contains("/market/closing/")) {
     status = marketStatus;
     data = "{\"up\":" + up + ",\"down\":" + down + ",\"flat\":" + flat + "}";
    } else if (path.contains("/prediction-verifications/closing/")) {
     predictionCalls.incrementAndGet();
     status = verificationStatus;
     data = verification;
    } else {
     status = 404;
     data = "null";
    }
    byte[] bytes = ("{\"code\":\"" + (status == 200 ? "OK" : "SERVICE_UNAVAILABLE") + "\",\"message\":\""
        + (status == 200 ? "成功" : "暂不可用") + "\",\"data\":" + (status == 200 ? data : "null") + "}")
        .getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
    exchange.sendResponseHeaders(status, bytes.length);
    exchange.getResponseBody().write(bytes);
   } catch (RuntimeException failure) {
    try { exchange.sendResponseHeaders(500, -1); } catch (IOException ignored) {}
   } finally {
    exchange.close();
   }
  }

  private String account(String owner, boolean target) {
   var text = "{\"userId\":\"" + owner + "\",\"status\":\"" + accountStatus + "\",\"revision\":" + revision
       + ",\"emailVerified\":" + emailVerified + ",\"checkedAt\":\"" + checkedAt + "\"";
   if (target) text += ",\"email\":" + (emailVerified ? "\"" + EMAIL + "\"" : "null");
   return text + "}";
  }

  private static String owner(String path) {
   return path.split("/")[4];
  }

  private String watchlistJson() {
   var text = new StringBuilder("[");
   for (int i = 0; i < watchlist.size(); i++) {
    if (i > 0) text.append(',');
    text.append('"').append(watchlist.get(i)).append('"');
   }
   return text.append(']').toString();
  }

  @Override public void close() { server.stop(0); }
 }

 static JsonNode json(String text) {
  try { return MAPPER.readTree(text); } catch (IOException error) { throw new IllegalStateException(error); }
 }
}
