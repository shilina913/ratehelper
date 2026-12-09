package com.ratehelper;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class BankQuoteTool {
    private static final Set<String> CURRENCIES = Set.of("USD", "EUR", "JPY", "HKD");
    private static final Set<String> RATE_TYPES = Set.of("SPOT_BUY", "SPOT_SELL", "CASH_BUY", "CASH_SELL");
    private static final java.util.concurrent.ScheduledExecutorService BODY_TIMEOUT =
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor(task -> {
                Thread thread = new Thread(task, "bank-response-timeout");
                thread.setDaemon(true);
                return thread;
            });
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final ObjectMapper mapper;

    public BankQuoteTool(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    record Query(String baseCurrency, String quoteCurrency, String rateType) {}
    record Quote(String baseCurrency, String quoteCurrency, String rateType, String price,
                 int unit, String publishedAt, String source, String status) {}
    record Lookup(Query query, String status, Quote quote, boolean requested, String requestUrl, Map<String, String> parameters,
                  Integer httpStatus, String rawResponse, String issue) {
        String responseText() {
            return switch (status) {
                case "ok" -> "已查询到银行挂牌价。";
                case "stale" -> "银行目前仅返回上期报价。";
                case "missing" -> "该牌价当前未挂牌。";
                case "disabled" -> "当前工作区的银行汇率插件未启用。";
                case "unconfigured" -> "银行挂牌价接口尚未配置。";
                case "rejected" -> "银行拒绝请求，请检查插件入参。";
                case "badResponse" -> "银行返回结果校验失败，请检查插件出参映射。";
                case "invalid" -> "请选择支持的币种和牌价类型。";
                default -> "银行接口暂时无法查询，请稍后重试。";
            };
        }
    }

    public final class Turn {
        private final PluginController.Configuration configuration;
        private final Map<Query, Lookup> results = new LinkedHashMap<>();

        Turn(PluginController.Configuration configuration) {
            this.configuration = configuration;
        }

        @Tool(name = "query_bank_quote", description = "查询本行外币兑人民币的指定档挂牌价。只有用户要求当前报价且条件明确时才调用。")
        public synchronized String query(
                @ToolParam(name = "baseCurrency", description = "USD、EUR、JPY 或 HKD", required = true) String currency,
                @ToolParam(name = "rateType", description = "银行视角。SPOT_BUY、SPOT_SELL、CASH_BUY 或 CASH_SELL", required = true) String rateType) {
            var query = new Query(currency, "CNY", rateType);
            return results.computeIfAbsent(query, key -> lookup(key, configuration)).responseText();
        }

        synchronized List<Lookup> results() {
            return List.copyOf(results.values());
        }
    }

    Lookup lookup(Query query, PluginController.Configuration configuration) {
        if (!configuration.enabled()) return result(query, "disabled", null, false, null, Map.of(), null, null, null);
        if (query == null || query.baseCurrency() == null || query.rateType() == null ||
                !CURRENCIES.contains(query.baseCurrency()) || !RATE_TYPES.contains(query.rateType()) ||
                !"CNY".equals(query.quoteCurrency()))
            return result(query, "invalid", null, false, null, Map.of(), null, null, "查询条件无效");
        if (configuration.url().isBlank())
            return result(query, "unconfigured", null, false, null, Map.of(), null, null, null);

        Map<String, String> values = Map.of("baseCurrency", query.baseCurrency(), "quoteCurrency", "CNY", "rateType", query.rateType());
        Map<String, String> parameters = new LinkedHashMap<>();
        configuration.input().forEach((name, field) -> parameters.put(field.path(), values.get(name)));
        String encoded = parameters.entrySet().stream().map(e -> encode(e.getKey()) + "=" + encode(e.getValue()))
                .collect(java.util.stream.Collectors.joining("&"));
        String url = configuration.url() + "?" + encoded;
        Integer statusCode = null;
        String raw = null;
        try {
            var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMillis(configuration.timeout())).GET().build();
            var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            statusCode = response.statusCode();
            try (var stream = response.body()) {
                var expired = new java.util.concurrent.atomic.AtomicBoolean();
                var timer = BODY_TIMEOUT.schedule(() -> {
                    expired.set(true);
                    try { stream.close(); } catch (IOException ignored) { }
                }, configuration.timeout(), java.util.concurrent.TimeUnit.MILLISECONDS);
                try {
                    byte[] bytes = stream.readNBytes(262145);
                    if (expired.get()) throw new java.net.http.HttpTimeoutException("Response timed out");
                    if (bytes.length > 262144)
                        return result(query, "badResponse", null, true, url, parameters, statusCode, null, "响应超过 256 KB");
                    raw = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
                } finally {
                    timer.cancel(false);
                }
            }
            if (statusCode < 200 || statusCode >= 300)
                return result(query, statusCode < 500 ? "rejected" : "unavailable", null, true, url, parameters, statusCode, raw, "HTTP " + statusCode);
            JsonNode data;
            try { data = mapper.readTree(raw); }
            catch (IOException error) { return result(query, "badResponse", null, true, url, parameters, statusCode, raw, "响应不是有效 JSON"); }
            if (data == null) throw new IllegalArgumentException("响应为空");
            String status = field(data, configuration, "status").asText();
            if (status.equals("missing") || status.equals("timeout"))
                return result(query, status.equals("timeout") ? "unavailable" : status, null, true, url, parameters, statusCode, raw, null);
            if (!Set.of("ok", "stale").contains(status)) throw new IllegalArgumentException("status 无效");
            String price = field(data, configuration, "price").asText();
            int unit = field(data, configuration, "unit").asInt();
            String time = field(data, configuration, "publishedAt").asText();
            String source = field(data, configuration, "source").asText();
            OffsetDateTime.parse(time);
            if (!price.matches("[0-9]+(?:[.][0-9]+)?") || unit <= 0 || source.isBlank())
                throw new IllegalArgumentException("价格、单位或来源无效");
            for (String name : values.keySet()) {
                if (configuration.output().containsKey(name)) {
                    JsonNode echoed = field(data, configuration, name);
                    if (!echoed.isMissingNode() && !echoed.asText().equals(values.get(name)))
                        throw new IllegalArgumentException(name + " 与查询不一致");
                }
            }
            Quote quote = new Quote(query.baseCurrency(), "CNY", query.rateType(), price, unit, time, source, status);
            return result(query, status, quote, true, url, parameters, statusCode, raw, null);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
        } catch (IllegalArgumentException | java.time.format.DateTimeParseException failure) {
            return result(query, "badResponse", null, true, url, parameters, statusCode, raw, failure.getMessage());
        } catch (IOException failure) {
            return result(query, "unavailable", null, true, url, parameters, statusCode, raw, "接口暂时不可用或超时");
        }
        return result(query, "unavailable", null, true, url, parameters, statusCode, raw, "查询已停止");
    }

    private static JsonNode field(JsonNode data, PluginController.Configuration configuration, String name) {
        var definition = configuration.output().get(name);
        JsonNode value = data.at(definition.path());
        if (value.isMissingNode() && !definition.required()) return value;
        boolean matches = "integer".equals(definition.type()) ?
                value.isIntegralNumber() && value.canConvertToInt() : value.isTextual();
        if (!matches) throw new IllegalArgumentException(name + " 字段缺失或类型错误，路径 " + definition.path());
        return value;
    }

    private static String encode(String text) {
        return java.net.URLEncoder.encode(text, java.nio.charset.StandardCharsets.UTF_8);
    }

    private static Lookup result(Query query, String status, Quote quote, boolean requested, String url,
                                 Map<String, String> parameters, Integer httpStatus, String raw, String issue) {
        return new Lookup(query, status, quote, requested, url, parameters, httpStatus, raw, issue);
    }
}
