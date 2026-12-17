package com.family.finance.service.lite;

import com.family.finance.repository.LiteGoldQuoteMapper;
import com.family.finance.repository.LiteGoldQuoteMapper.Quote;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Optional;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
@Slf4j
public class LiteGoldMarket {
    private static final String DAILY = "https://www.sge.com.cn/sjzx/quotation_daily_new";
    private static final Pattern COMMENT = Pattern.compile("<!--.*?-->", Pattern.DOTALL);
    private static final Pattern ROW = Pattern.compile("<tr(?:\\s[^>]*)?>(.*?)</tr>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private static final Pattern CELL = Pattern.compile("<td(?:\\s[^>]*)?>\\s*([^<]*?)\\s*</td>",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private final LiteGoldQuoteMapper quotes;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @org.springframework.beans.factory.annotation.Value("${household.online-gold:false}")
    private boolean onlineGold;

    public boolean online() { return onlineGold; }

    public Quote current() {
        if (!onlineGold) return null;
        return quotes.current();
    }

    public boolean stale(Quote quote) {
        return quote != null && (quote.failed()
                || (quote.tradeDate() != null && quote.tradeDate().plusDays(3).isBefore(LocalDate.now(LiteMonths.ZONE))));
    }

    @Scheduled(fixedDelay = 900_000, initialDelay = 15_000)
    public void refresh() {
        if (!onlineGold) return;
        var today = LocalDate.now(LiteMonths.ZONE);
        if (!quotes.requested(today.withDayOfMonth(1))) return;
        var request = HttpRequest.newBuilder(URI.create(DAILY + "?start_date=" + today.minusDays(9) + "&end_date=" + today))
                .timeout(Duration.ofSeconds(10)).header("User-Agent", "Mozilla/5.0").GET().build();
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.ofString());
            var result = response.statusCode() == 200 ? parse(response.body(), today) : Optional.<Quote>empty();
            if (result.isPresent()) {
                var quote = result.get();
                quotes.accept(quote.tradeDate(), quote.price());
            } else {
                quotes.failure();
                log.warn("上金所 Au99.99 日行情无有效收盘数据，HTTP {}", response.statusCode());
            }
        } catch (IOException failure) {
            quotes.failure();
            log.warn("上金所 Au99.99 日行情获取失败，{}", failure.getClass().getSimpleName());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    static Optional<Quote> parse(String html, LocalDate today) {
        Quote latest = null;
        var rows = ROW.matcher(COMMENT.matcher(html).replaceAll(""));
        while (rows.find()) {
            var fields = new ArrayList<String>();
            var cells = CELL.matcher(rows.group(1));
            while (cells.find()) fields.add(cells.group(1).strip());
            if (fields.size() < 6 || !"Au99.99".equals(fields.get(1))) continue;
            try {
                var tradeDate = LocalDate.parse(fields.get(0));
                var price = new BigDecimal(fields.get(5));
                if (tradeDate.isAfter(today) || price.signum() <= 0 || price.scale() > 4
                        || price.compareTo(BigDecimal.TEN.pow(14)) >= 0) continue;
                if (latest == null || tradeDate.isAfter(latest.tradeDate())) latest = new Quote(tradeDate, price, false);
            } catch (DateTimeParseException | NumberFormatException ignored) {
                // Holidays and incomplete sessions can appear as blank cells or dashes.
            }
        }
        return Optional.ofNullable(latest);
    }
}
