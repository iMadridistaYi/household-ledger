package com.family.finance.service.lite;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class LiteGoldMarketTest {
    @Test void offlineDoesNotReadQuotesOrStartRefresh() {
        var quotes = org.mockito.Mockito.mock(com.family.finance.repository.LiteGoldQuoteMapper.class);
        var market = new LiteGoldMarket(quotes);
        assertThat(market.online()).isFalse();
        assertThat(market.current()).isNull();
        market.refresh();
        org.mockito.Mockito.verifyNoInteractions(quotes);
    }

    @Test
    void latestPublishedDailyCloseUsesExactContractAndIgnoresInvalidRows() {
        var html = """
                <table><tr><td>2026-11-20</td><td>Au99.99</td><td>10</td><td>10</td><td>10</td><td>-</td></tr>
                <tr><td>2026-11-20</td><td>iAu99.99</td><td>700</td><td>700</td><td>700</td><td>800</td></tr>
                <tr>
                  <!-- <td>1</td> -->
                  <td style="width:80px">2026-11-19</td><td style="width:80px">Au99.99</td>
                  <td>810.00</td><td>816.00</td><td>793.44</td><td>801.93</td>
                </tr>
                <tr><td>2026-11-18</td><td>Au99.99</td><td>820</td><td>825</td><td>810</td><td>820</td></tr>
                </table>
                """;
        var result = LiteGoldMarket.parse(html, LocalDate.of(2026, 11, 20)).orElseThrow();
        assertThat(result.tradeDate()).isEqualTo(LocalDate.of(2026, 11, 19));
        assertThat(result.price()).isEqualByComparingTo("801.93");
    }
}
