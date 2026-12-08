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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class BankQuoteTool {
    private static final Set<String> CURRENCIES = Set.of("USD", "EUR", "JPY", "HKD");
    private static final Set<String> RATE_TYPES = Set.of("SPOT_BUY", "SPOT_SELL", "CASH_BUY", "CASH_SELL");
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final URI endpoint;
    private final ObjectMapper mapper;

    public BankQuoteTool(@Value("${ratehelper.bank.quote-url}") String url, ObjectMapper mapper) {
        this.endpoint = url.isBlank() ? null : URI.create(url);
        if (endpoint != null && (!Set.of("http", "https").contains(endpoint.getScheme()) ||
                endpoint.getHost() == null || endpoint.getRawQuery() != null ||
                endpoint.getRawUserInfo() != null || endpoint.getRawFragment() != null))
            throw new IllegalArgumentException("RATEHELPER_BANK_QUOTE_URL must be an HTTP(S) endpoint");
        this.mapper = mapper;
    }

    record Query(String baseCurrency, String quoteCurrency, String rateType) {}
    record Quote(String baseCurrency, String quoteCurrency, String rateType, String price,
                 int unit, String publishedAt, String source, String status) {}
    record Lookup(Query query, String status, Quote quote, boolean requested) {
        String responseText() {
            return switch (status) {
                case "ok" -> "已查询到银行挂牌价。";
                case "stale" -> "银行目前仅返回上期报价。";
                case "missing" -> "该牌价当前未挂牌。";
                case "disabled" -> "当前工作区的银行汇率插件未启用。";
                case "unconfigured" -> "银行挂牌价接口尚未配置。";
                case "invalid" -> "请选择支持的币种和牌价类型。";
                default -> "银行接口暂时无法查询，请稍后重试。";
            };
        }
    }

    public final class Turn {
        private final boolean enabled;
        private final Map<Query, Lookup> results = new LinkedHashMap<>();

        Turn(boolean enabled) {
            this.enabled = enabled;
        }

        @Tool(name = "query_bank_quote", description = "查询本行外币兑人民币的指定档挂牌价。只有用户要求当前报价且条件明确时才调用。")
        public synchronized String query(
                @ToolParam(name = "baseCurrency", description = "USD、EUR、JPY 或 HKD", required = true) String currency,
                @ToolParam(name = "rateType", description = "银行视角。SPOT_BUY、SPOT_SELL、CASH_BUY 或 CASH_SELL", required = true) String rateType) {
            var query = new Query(currency, "CNY", rateType);
            return results.computeIfAbsent(query, key -> lookup(key, enabled)).responseText();
        }

        synchronized List<Lookup> results() {
            return List.copyOf(results.values());
        }
    }

    private Lookup lookup(Query query, boolean enabled) {
        if (!enabled) return new Lookup(query, "disabled", null, false);
        if (query.baseCurrency() == null || query.rateType() == null ||
                !CURRENCIES.contains(query.baseCurrency()) || !RATE_TYPES.contains(query.rateType()))
            return new Lookup(query, "invalid", null, false);
        if (endpoint == null) return new Lookup(query, "unconfigured", null, false);

        URI uri = URI.create(endpoint + "?baseCurrency=" + query.baseCurrency() +
                "&quoteCurrency=CNY&rateType=" + query.rateType());
        var request = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(5)).GET().build();
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) return failed(query);
            JsonNode data = mapper.readTree(response.body());
            if (data == null) return failed(query);
            String status = data.path("status").asText();
            if (status.equals("missing")) return new Lookup(query, status, null, true);
            if (!status.equals("ok") && !status.equals("stale")) return failed(query);

            String price = data.path("price").asText();
            String time = data.path("publishedAt").asText();
            String source = data.path("source").asText();
            JsonNode unit = data.path("unit");
            OffsetDateTime.parse(time);
            if (!query.baseCurrency().equals(data.path("baseCurrency").asText())
                    || !"CNY".equals(data.path("quoteCurrency").asText())
                    || !query.rateType().equals(data.path("rateType").asText())
                    || !data.path("price").isTextual() || !price.matches("\\d+(?:\\.\\d+)?")
                    || !unit.isIntegralNumber() || !unit.canConvertToInt() || unit.asInt() <= 0
                    || !data.path("source").isTextual() || source.isBlank())
                return failed(query);
            return new Lookup(query, status,
                    new Quote(query.baseCurrency(), "CNY", query.rateType(), price, unit.asInt(), time, source, status), true);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            return failed(query);
        } catch (IOException | java.time.format.DateTimeParseException failure) {
            return failed(query);
        }
    }

    private static Lookup failed(Query query) {
        return new Lookup(query, "unavailable", null, true);
    }
}
