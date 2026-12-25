package com.homework.api.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.homework.api.common.Db;
import com.homework.api.config.AppProps;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 模型统一出口（OpenAI 兼容接口，换供应商只改配置）。
 * 429/5xx 重试一次；连续失败 6 次熔断 30 秒；每次调用记耗时和用量，不记作业内容。
 */
@Component
public class AiClient {
    private static final Logger ailog = LoggerFactory.getLogger("ai");
    private static final int BREAKER_THRESHOLD = 6;
    private static final long BREAKER_MS = 30_000;

    private final AppProps props;
    private final ObjectMapper mapper;
    private final Db db;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).version(HttpClient.Version.HTTP_1_1).build();
    private final AtomicInteger failures = new AtomicInteger();
    private final AtomicLong openUntil = new AtomicLong();
    private final java.util.concurrent.Semaphore gate;
    private final Map<String, Object> extra, quick;

    public AiClient(AppProps props, ObjectMapper mapper, Db db) {
        this.props = props;
        this.mapper = mapper;
        this.db = db;
        this.gate = new java.util.concurrent.Semaphore(Math.max(1, props.aiMaxConcurrent), true);
        this.extra = params("extra-body", props.aiExtraBody);
        this.quick = params("fast-body", props.aiFastBody);
    }

    /** 写错了就别启动：悄悄忽略的话，跑的就不是评测过的那套参数。 */
    private Map<String, Object> params(String name, String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            return java.util.Objects.requireNonNull(mapper.readValue(json, new com.fasterxml.jackson.core.type.TypeReference<LinkedHashMap<String, Object>>() {}));
        } catch (com.fasterxml.jackson.core.JsonProcessingException | NullPointerException e) {
            throw new IllegalStateException("homework.ai." + name + " 不是合法的 JSON 对象");
        }
    }

    /** 连续失败的保护期内先别派新任务，免得一批页面瞬间全失败。 */
    public boolean available() { return openUntil.get() <= System.currentTimeMillis(); }

    /** 配了快批参数，才分两遍批 */
    public boolean twoPass() { return !quick.isEmpty(); }

    /** @param fast 用快批的参数  @param image 可为空；有图时用视觉模型 */
    public JsonNode json(String purpose, boolean fast, String version, String prompt, byte[] image, Long pageId, int timeoutSeconds, int maxTokens) {
        enter(timeoutSeconds);
        try {
            return doJson(purpose, fast, version, prompt, image, pageId, timeoutSeconds, maxTokens);
        } finally {
            gate.release();
        }
    }

    /** 排队等名额；等太久就当繁忙，不无限堆积。 */
    private void enter(int seconds) {
        try {
            if (!gate.tryAcquire(Math.max(5, seconds / 5), java.util.concurrent.TimeUnit.SECONDS)) {
                ailog.warn("排队等模型超时，max-concurrent={}", props.aiMaxConcurrent);
                throw new AiException("busy");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AiException("interrupted");
        }
    }

    private JsonNode doJson(String purpose, boolean fast, String version, String prompt, byte[] image, Long pageId, int timeoutSeconds, int maxTokens) {
        if (!props.aiConfigured()) throw new AiException("not_configured");
        if (openUntil.get() > System.currentTimeMillis()) throw new AiException("breaker_open");
        String asked = image != null ? props.visionModel : props.textModel(), model = asked;
        long t0 = System.currentTimeMillis();
        String err = "unknown";
        int in = 0, out = 0;
        try {
            for (int attempt = 0; attempt < 2; attempt++) {
                // 两次加起来也不超过总时限：家长在等的请求，网关 95 秒就断
                int left = timeoutSeconds - (int) ((System.currentTimeMillis() - t0) / 1000);
                if (attempt > 0 && left < 8) break;
                HttpRequest req = build(asked, fast, prompt, image, left, maxTokens, false);
                HttpResponse<String> res = send(req, HttpResponse.BodyHandlers.ofString());
                int code = res.statusCode();
                if (code / 100 == 2) {
                    JsonNode root = mapper.readTree(res.body());
                    model = actual(model, root);
                    in += root.path("usage").path("prompt_tokens").asInt(0);
                    out += root.path("usage").path("completion_tokens").asInt(0);
                    JsonNode parsed = parse(root.path("choices").path(0).path("message").path("content").asText(""));
                    if (parsed != null) {
                        failures.set(0);
                        record(purpose, model, version, pageId, true, "", t0, in, out);
                        return parsed;
                    }
                    err = "bad_json";
                    continue;
                }
                err = code == 401 || code == 403 ? "auth_" + code : code == 429 ? "rate_limited" : "http_" + code;
                if (code != 429 && code / 100 != 5) break;
                if (attempt == 0) Thread.sleep(code == 429 ? 3000 : 1200);
            }
        } catch (AiException e) {
            err = e.type;
        } catch (HttpTimeoutException e) {
            err = e instanceof java.net.http.HttpConnectTimeoutException ? "connect" : "timeout"; // 连不上和答得慢分开记
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            err = "interrupted";
        } catch (Exception e) {
            err = "io_" + e.getClass().getSimpleName();
        }
        fail(err);
        record(purpose, model, version, pageId, false, err, t0, in, out);
        throw new AiException(err);
    }

    /**
     * 流式：每收到一段就把「到目前为止的全文」交给 onText，它返回 false 就提前断开。没开始输出前的 429/5xx 重试一次，开始后失败直接抛出，由任务队列整页重来。
     * 总时限由看门狗断开，防止上游卡住占着线程。
     */
    public void stream(String purpose, boolean fast, String version, String prompt, byte[] image, Long pageId, int timeoutSeconds, int maxTokens, java.util.function.Predicate<CharSequence> onText) {
        enter(timeoutSeconds);
        try {
            doStream(purpose, fast, version, prompt, image, pageId, timeoutSeconds, maxTokens, onText);
        } finally {
            gate.release();
        }
    }

    private void doStream(String purpose, boolean fast, String version, String prompt, byte[] image, Long pageId, int timeoutSeconds, int maxTokens, java.util.function.Predicate<CharSequence> onText) {
        if (!props.aiConfigured()) throw new AiException("not_configured");
        if (openUntil.get() > System.currentTimeMillis()) throw new AiException("breaker_open");
        String asked = props.visionModel, model = asked;
        long t0 = System.currentTimeMillis();
        String err = "unknown";
        int in = 0, out = 0;
        var timedOut = new java.util.concurrent.atomic.AtomicBoolean();
        try {
            for (int attempt = 0; attempt < 2; attempt++) {
                int left = timeoutSeconds - (int) ((System.currentTimeMillis() - t0) / 1000);
                if (attempt > 0 && left < 15) break;
                HttpRequest req = build(asked, fast, prompt, image, left, maxTokens, true);
                var res = send(req, HttpResponse.BodyHandlers.ofInputStream());
                int code = res.statusCode();
                if (code / 100 != 2) {
                    res.body().close();
                    err = code == 401 || code == 403 ? "auth_" + code : code == 429 ? "rate_limited" : "http_" + code;
                    if (code != 429 && code / 100 != 5) break;
                    if (attempt == 0) Thread.sleep(code == 429 ? 3000 : 1200);
                    continue;
                }
                var body = res.body();
                var dog = WATCHDOG.schedule(() -> { timedOut.set(true); try { body.close(); } catch (Exception ignored) { } },
                        Math.max(5000, timeoutSeconds * 1000L - (System.currentTimeMillis() - t0)), java.util.concurrent.TimeUnit.MILLISECONDS);
                StringBuilder all = new StringBuilder();
                String finish = "";
                try (var br = new java.io.BufferedReader(new java.io.InputStreamReader(body, java.nio.charset.StandardCharsets.UTF_8))) {
                    for (String line; (line = br.readLine()) != null; ) {
                        if (!line.startsWith("data:")) continue;
                        String d = line.substring(5).trim();
                        if (d.isEmpty()) continue;
                        if (d.equals("[DONE]")) break;
                        JsonNode n = mapper.readTree(d);
                        model = actual(model, n);
                        in = n.path("usage").path("prompt_tokens").asInt(in);
                        out = n.path("usage").path("completion_tokens").asInt(out);
                        JsonNode c = n.path("choices").path(0);
                        if (c.path("finish_reason").isTextual()) finish = c.path("finish_reason").asText();
                        String delta = c.path("delta").path("content").asText("");
                        if (delta.isEmpty()) continue;
                        all.append(delta);
                        if (!onText.test(all)) {
                            record(purpose, model, version, pageId, true, "stopped", t0, in, out);
                            return;
                        }
                    }
                } finally {
                    dog.cancel(false);
                }
                if (timedOut.get()) { err = "timeout"; break; }
                if (all.isEmpty()) { err = "empty"; continue; }
                if (finish.equals("length")) { err = "truncated"; break; }
                failures.set(0);
                record(purpose, model, version, pageId, true, "", t0, in, out);
                return;
            }
        } catch (AiException e) {
            err = e.type;
        } catch (HttpTimeoutException e) {
            err = e instanceof java.net.http.HttpConnectTimeoutException ? "connect" : "timeout"; // 连不上和答得慢分开记
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            err = "interrupted";
        } catch (java.io.IOException e) {
            err = timedOut.get() ? "timeout" : "io_" + e.getClass().getSimpleName();
        } catch (RuntimeException e) {
            throw e; // 落库等自身错误，不算模型故障
        } catch (Exception e) {
            err = "io_" + e.getClass().getSimpleName();
        }
        fail(err);
        record(purpose, model, version, pageId, false, err, t0, in, out);
        throw new AiException(err);
    }

    private static final java.util.concurrent.ScheduledExecutorService WATCHDOG = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "ai-watchdog");
        t.setDaemon(true);
        return t;
    });

    /** 复用的连接可能刚被对方关掉：还没收到任何响应就断开的，换条连接再发一次。超时不重发。 */
    private <T> HttpResponse<T> send(HttpRequest req, HttpResponse.BodyHandler<T> h) throws java.io.IOException, InterruptedException {
        try {
            return http.send(req, h);
        } catch (HttpTimeoutException e) {
            if (!(e instanceof java.net.http.HttpConnectTimeoutException)) throw e;
            return http.send(req, h);
        } catch (java.io.IOException e) {
            Thread.sleep(400);
            return http.send(req, h);
        }
    }

    /** 网关可能悄悄换模型：把实际应答的模型也记下来，准确率变了才查得到原因。 */
    private String actual(String asked, JsonNode res) {
        String real = res.path("model").asText(""), want = props.expectModel;
        if (!real.isEmpty() && want != null && !want.isBlank() && java.util.Arrays.stream(want.split(",")).map(String::trim).noneMatch(w -> !w.isEmpty() && real.contains(w))) {
            ailog.error("应答的不是评测过的模型 asked={} real={} want={}", asked, real, want);
            throw new AiException("wrong_model");
        }
        if (real.isEmpty() || asked.contains(" → ") || real.equals(asked)) return asked;
        String s = asked + " → " + real;
        return s.length() > 80 ? s.substring(0, 80) : s;
    }

    private void fail(String err) {
        if (err.equals("interrupted")) return; // 我们自己叫停的，不算模型故障
        if (failures.incrementAndGet() < BREAKER_THRESHOLD) return;
        openUntil.set(System.currentTimeMillis() + BREAKER_MS);
        failures.set(0);
        ailog.error("模型连续失败，暂停 {} 秒 lastError={}", BREAKER_MS / 1000, err);
    }

    private HttpRequest build(String model, boolean fast, String prompt, byte[] image, int timeoutSeconds, int maxTokens, boolean stream) throws Exception {
        List<Map<String, Object>> content = new ArrayList<>();
        if (image != null) content.add(Map.of("type", "image_url", "image_url",
                Map.of("url", "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(image))));
        content.add(Map.of("type", "text", "text", prompt));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("messages", List.of(Map.of("role", "user", "content", content)));
        body.put("max_tokens", maxTokens);
        body.putAll(extra);
        if (fast) body.putAll(quick);
        if (stream) {
            body.put("stream", true);
            body.put("stream_options", Map.of("include_usage", true));
        }
        return HttpRequest.newBuilder(URI.create(props.aiBaseUrl.replaceAll("/+$", "") + "/chat/completions"))
                .timeout(Duration.ofSeconds(timeoutSeconds))
                .header("Authorization", "Bearer " + props.aiApiKey)
                .header("Content-Type", "application/json")
                .header("User-Agent", "homework-api/1.0")
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                .build();
    }

    /** 模型常在 JSON 外包 ``` 或多说一句，只取最外层大括号。 */
    JsonNode parse(String text) {
        int a = text.indexOf('{'), b = text.lastIndexOf('}');
        if (a < 0 || b <= a) return null;
        try {
            return mapper.readTree(text.substring(a, b + 1));
        } catch (Exception e) {
            return null;
        }
    }

    private void record(String purpose, String model, String version, Long pageId, boolean ok, String err, long t0, int in, int out) {
        int ms = (int) (System.currentTimeMillis() - t0);
        ailog.info("模型调用 purpose={} v={} model={} page={} ok={} err={} ms={} in={} out={}", purpose, version, model, pageId, ok, err, ms, in, out);
        try {
            db.update("INSERT INTO hw_ai_call(purpose,model,prompt_version,page_id,ok,error_type,ms,prompt_tokens,completion_tokens) VALUES (?,?,?,?,?,?,?,?,?)",
                    purpose, model, version, pageId, ok, err, ms, in, out);
        } catch (Exception e) {
            ailog.warn("模型用量落库失败 {}", e.toString());
        }
    }
}
