package app.splitmint.expenses;

import app.splitmint.common.ApiException;
import app.splitmint.common.Currencies;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Exchange rates for trip mode, from the Frankfurter API (European Central Bank reference rates: free, no key,
 * no sign-up). Each rate is cached in the database, so a day's rate is fetched once. If the service is down or
 * doesn't cover a currency, the app asks the person to type the rate instead.
 */
@Service
public class FxService {
    private static final Logger log = LoggerFactory.getLogger(FxService.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final BigDecimal MAX_RATE = new BigDecimal("1000000");
    private static final LocalDate FIRST = LocalDate.of(1999, 1, 4);   // the first ECB reference rate

    private final JdbcClient jdbc;
    private final String baseUrl;
    private final boolean enabled;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(4)).proxy(ProxySelector.getDefault()).followRedirects(HttpClient.Redirect.NORMAL).build();

    public FxService(JdbcClient jdbc, @Value("${splitmint.fx.url:https://api.frankfurter.dev/v1}") String baseUrl,
                     @Value("${splitmint.fx.enabled:true}") boolean enabled) {
        this.jdbc = jdbc;
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.enabled = enabled;
    }

    public record Rate(String from, String to, String rate, LocalDate rateDate, LocalDate askedFor, String source) {}

    public Rate rate(String rawFrom, String rawTo, LocalDate asked) {
        String from = Currencies.require(rawFrom), to = Currencies.require(rawTo);
        LocalDate day = asked == null || asked.isAfter(LocalDate.now()) ? LocalDate.now() : asked;
        if (day.isBefore(FIRST)) throw unavailable("fx_too_old", "There's no rate that far back. Type the rate yourself.");
        if (from.equals(to)) return new Rate(from, to, "1", day, day, "same");
        record Cached(BigDecimal rate, LocalDate rateDate) {}
        Optional<Cached> hit = jdbc.sql("SELECT rate, rate_date FROM fx_rates WHERE base = ? AND quote = ? AND asked_for = ?")
                .params(from, to, day).query(Cached.class).optional();
        if (hit.isPresent()) return new Rate(from, to, plain(hit.get().rate()), hit.get().rateDate(), day, "frankfurter");
        if (!enabled) throw unavailable("fx_unavailable", "Automatic rates are switched off. Type the rate yourself.");

        JsonNode body;
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + "/" + day + "?base=" + from + "&symbols=" + to))
                    .timeout(Duration.ofSeconds(6)).header("Accept", "application/json").header("User-Agent", "Splitmint").GET().build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() == 404 || res.statusCode() == 422)
                throw unavailable("fx_not_covered", "There's no published rate for " + from + ". Type the rate yourself.");
            if (res.statusCode() != 200) throw new IllegalStateException("status " + res.statusCode());
            body = JSON.readTree(res.body());
        } catch (ApiException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable("fx_unavailable", "Couldn't get the rate just now. Type it yourself, or try again.");
        } catch (Exception e) {
            log.warn("Exchange rate lookup failed for {}->{} on {}: {}", from, to, day, e.toString());
            throw unavailable("fx_unavailable", "Couldn't get the rate just now. Type it yourself, or try again.");
        }
        JsonNode r = body.path("rates").path(to);
        if (!r.isNumber()) throw unavailable("fx_not_covered", "There's no published rate for " + from + " to " + to + ". Type the rate yourself.");
        BigDecimal rate = r.decimalValue().setScale(8, RoundingMode.HALF_UP);
        LocalDate rateDate = LocalDate.parse(body.path("date").asString(day.toString()));
        jdbc.sql("""
                INSERT INTO fx_rates(base, quote, asked_for, rate, rate_date) VALUES (?,?,?,?,?)
                ON CONFLICT (base, quote, asked_for) DO NOTHING""").params(from, to, day, rate, rateDate).update();
        return new Rate(from, to, plain(rate), rateDate, day, "frankfurter");
    }

    /** A rate as typed: a positive decimal with at most 8 places, below a million. */
    public static BigDecimal parseRate(String raw) {
        BigDecimal r;
        try {
            r = new BigDecimal(raw == null ? "" : raw.trim().replace(",", ""));
        } catch (NumberFormatException e) {
            throw ApiException.badRequest("invalid_rate", "Enter the rate as a number, like 83.25");
        }
        if (r.signum() <= 0 || r.compareTo(MAX_RATE) >= 0 || r.stripTrailingZeros().scale() > 8)
            throw ApiException.badRequest("invalid_rate", "Enter a rate above 0, with at most 8 decimal places");
        return r;
    }

    /** Converts minor units of one currency into minor units of another, rounding half up. */
    public static long convert(long minor, String from, String to, BigDecimal rate) {
        int shift = Currencies.digits(to) - Currencies.digits(from);
        return BigDecimal.valueOf(minor).multiply(rate).movePointRight(shift).setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    private static String plain(BigDecimal b) { return b.stripTrailingZeros().toPlainString(); }

    private static ApiException unavailable(String code, String message) {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, code, message);
    }
}
