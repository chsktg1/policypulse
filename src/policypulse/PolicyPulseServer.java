package policypulse;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * REST API on the JDK built-in HttpServer.
 *   POST /v1/policies        {"id","holderName","annualPremiumCents","mode","startDate"}
 *   POST /v1/payments        {"policyId","amountCents","paymentDate"}
 *   GET  /v1/policies/{id}
 *   GET  /v1/lapse-risk?asOf=YYYY-MM-DD&days=N
 *   GET  /health
 */
public final class PolicyPulseServer {
    private final InMemoryPolicyStore store;
    private HttpServer server;

    public PolicyPulseServer(InMemoryPolicyStore store) {
        this.store = store;
    }

    public void start(int port) throws IOException {
        server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/health", ex -> respond(ex, 200, "{\"status\":\"ok\"}"));
        server.createContext("/v1/policies", this::handlePolicies);
        server.createContext("/v1/payments", this::handlePayments);
        server.createContext("/v1/lapse-risk", this::handleLapseRisk);
        server.start();
    }

    public int port() { return server.getAddress().getPort(); }
    public void stop() { if (server != null) server.stop(0); }

    private void handlePolicies(HttpExchange ex) throws IOException {
        try {
            String path = ex.getRequestURI().getPath();
            if ("POST".equals(ex.getRequestMethod()) && path.equals("/v1/policies")) {
                String body = readBody(ex);
                String id = Json.stringField(body, "id");
                String holder = Json.stringField(body, "holderName");
                Long premium = Json.longField(body, "annualPremiumCents");
                String mode = Json.stringField(body, "mode");
                String start = Json.stringField(body, "startDate");
                if (id == null || holder == null || premium == null || mode == null || start == null) {
                    respond(ex, 400, "{\"error\":\"id, holderName, annualPremiumCents, mode and startDate are required\"}");
                    return;
                }
                Policy p = new Policy(id, holder, premium, BillingMode.valueOf(mode), LocalDate.parse(start));
                store.create(p);
                respond(ex, 201, policyJson(p));
            } else if ("GET".equals(ex.getRequestMethod()) && path.startsWith("/v1/policies/")) {
                String id = path.substring("/v1/policies/".length());
                var found = store.find(id);
                if (found.isEmpty()) respond(ex, 404, "{\"error\":\"policy not found: " + Json.esc(id) + "\"}");
                else respond(ex, 200, policyJson(found.get()));
            } else {
                respond(ex, 404, "{\"error\":\"not found\"}");
            }
        } catch (IllegalArgumentException e) {
            respond(ex, 400, "{\"error\":\"" + Json.esc(String.valueOf(e.getMessage())) + "\"}");
        } catch (Exception e) {
            respond(ex, 500, "{\"error\":\"" + Json.esc(String.valueOf(e.getMessage())) + "\"}");
        }
    }

    private void handlePayments(HttpExchange ex) throws IOException {
        try {
            if (!"POST".equals(ex.getRequestMethod())) { respond(ex, 404, "{\"error\":\"not found\"}"); return; }
            String body = readBody(ex);
            String policyId = Json.stringField(body, "policyId");
            Long amount = Json.longField(body, "amountCents");
            String date = Json.stringField(body, "paymentDate");
            if (policyId == null || amount == null || date == null) {
                respond(ex, 400, "{\"error\":\"policyId, amountCents and paymentDate are required\"}");
                return;
            }
            var found = store.find(policyId);
            if (found.isEmpty()) { respond(ex, 404, "{\"error\":\"policy not found: " + Json.esc(policyId) + "\"}"); return; }
            Policy p = found.get();
            p.recordPayment(amount, LocalDate.parse(date));
            respond(ex, 200, policyJson(p));
        } catch (IllegalStateException e) {
            respond(ex, 409, "{\"error\":\"" + Json.esc(String.valueOf(e.getMessage())) + "\"}");
        } catch (IllegalArgumentException e) {
            respond(ex, 400, "{\"error\":\"" + Json.esc(String.valueOf(e.getMessage())) + "\"}");
        } catch (Exception e) {
            respond(ex, 500, "{\"error\":\"" + Json.esc(String.valueOf(e.getMessage())) + "\"}");
        }
    }

    private void handleLapseRisk(HttpExchange ex) throws IOException {
        try {
            if (!"GET".equals(ex.getRequestMethod())) { respond(ex, 404, "{\"error\":\"not found\"}"); return; }
            Map<String, String> q = query(ex.getRequestURI().getRawQuery());
            String asOf = q.get("asOf");
            String days = q.getOrDefault("days", "30");
            if (asOf == null) { respond(ex, 400, "{\"error\":\"asOf query parameter is required\"}"); return; }
            List<LapseRiskReport.Entry> entries =
                    LapseRiskReport.generate(store.all(), LocalDate.parse(asOf), Integer.parseInt(days));
            StringBuilder sb = new StringBuilder("{\"asOf\":\"").append(asOf)
                    .append("\",\"days\":").append(days).append(",\"atRisk\":[");
            for (int i = 0; i < entries.size(); i++) {
                LapseRiskReport.Entry e = entries.get(i);
                if (i > 0) sb.append(',');
                sb.append("{\"policyId\":\"").append(Json.esc(e.policyId()))
                  .append("\",\"holderName\":\"").append(Json.esc(e.holderName()))
                  .append("\",\"nextDueDate\":\"").append(e.nextDueDate())
                  .append("\",\"projectedGraceStart\":\"").append(e.projectedGraceStart())
                  .append("\",\"amountDueCents\":").append(e.amountDueCents()).append('}');
            }
            sb.append("]}");
            respond(ex, 200, sb.toString());
        } catch (IllegalArgumentException e) {
            respond(ex, 400, "{\"error\":\"" + Json.esc(String.valueOf(e.getMessage())) + "\"}");
        } catch (Exception e) {
            respond(ex, 500, "{\"error\":\"" + Json.esc(String.valueOf(e.getMessage())) + "\"}");
        }
    }

    static String policyJson(Policy p) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"id\":\"").append(Json.esc(p.id()))
          .append("\",\"holderName\":\"").append(Json.esc(p.holderName()))
          .append("\",\"annualPremiumCents\":").append(p.annualPremiumCents())
          .append(",\"mode\":\"").append(p.mode())
          .append("\",\"startDate\":\"").append(p.startDate())
          .append("\",\"status\":\"").append(p.status())
          .append("\",\"paidInstallments\":").append(p.paidInstallments())
          .append(",\"schedule\":[");
        List<PremiumSchedule.Installment> s = p.schedule();
        for (int i = 0; i < s.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"index\":").append(s.get(i).index())
              .append(",\"dueDate\":\"").append(s.get(i).dueDate())
              .append("\",\"amountCents\":").append(s.get(i).amountCents()).append('}');
        }
        return sb.append("]}").toString();
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> map = new java.util.HashMap<>();
        if (raw == null) return map;
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) map.put(pair.substring(0, eq), java.net.URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
        }
        return map;
    }

    private static String readBody(HttpExchange ex) throws IOException {
        return new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    }

    private static void respond(HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
    }
}
