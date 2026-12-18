package app.splitmint.scan;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class ReceiptParserTest {
    static final LocalDate TODAY = LocalDate.of(2026, 12, 18);

    @Test
    void restaurantBillWithTaxesUsesTheGrandTotal() {
        var r = ReceiptParser.parse("""
                THE BOMBAY CANTEEN CAFE
                Kamala Mills, Mumbai
                GSTIN: 27AAACT1234A1Z1
                Date: 05/12/2026 Table: 12
                Paneer Tikka      1   325.00
                Butter Naan       4   240.00
                Masala Chai       2   120.00
                Sub Total               685.00
                CGST @2.5%               17.13
                SGST @2.5%               17.13
                Service Charge           34.25
                Round Off                -0.01
                Grand Total             753.50
                Paid by UPI             753.50
                """, TODAY);
        assertThat(r.totalMinor()).isEqualTo(75350);
        assertThat(r.totalFromLabel()).isTrue();
        assertThat(r.merchant()).isEqualTo("The Bombay Canteen Cafe");
        assertThat(r.date()).isEqualTo(LocalDate.of(2026, 12, 5));
        assertThat(r.currency()).isEqualTo("INR");
        assertThat(r.category()).isEqualTo("food");
        assertThat(r.items()).extracting(ReceiptParser.Item::name).containsExactly("Paneer Tikka", "Butter Naan", "Masala Chai");
        assertThat(r.items()).extracting(ReceiptParser.Item::amountMinor).contains(32500L, 24000L, 12000L);
    }

    @Test
    void indianDigitGroupingAndAWrappedTotal() {
        var r = ReceiptParser.parse("""
                SHARMA ELECTRONICS STORE
                Invoice No 3321   12-Nov-2026
                LED TV 43 inch     1,05,000.00
                Net Amount Payable
                Rs. 1,23,900.00
                """, TODAY);
        assertThat(r.totalMinor()).isEqualTo(12_390_000L);
        assertThat(r.date()).isEqualTo(LocalDate.of(2026, 11, 12));
        assertThat(r.category()).isEqualTo("shopping");
    }

    @Test
    void subtotalAndItemCountAreNotMistakenForTheTotal() {
        var r = ReceiptParser.parse("""
                CORNER MART
                Total Items: 7
                Sub-Total 410.00
                Total Qty 7
                TOTAL 431.00
                """, TODAY);
        assertThat(r.totalMinor()).isEqualTo(43100);
    }

    @Test
    void foreignBillsAndMonthNameDates() {
        var r = ReceiptParser.parse("""
                Blue Bottle Coffee
                Dec 3, 2026 9:41 AM
                Latte                $5.75
                Croissant            $4.25
                Tax                  $0.89
                Total               $10.89
                """, TODAY);
        assertThat(r.currency()).isEqualTo("USD");
        assertThat(r.totalMinor()).isEqualTo(1089);
        assertThat(r.date()).isEqualTo(LocalDate.of(2026, 12, 3));
        assertThat(r.category()).isEqualTo("food");
    }

    @Test
    void withoutALabelItFallsBackToTheLargestAmountAndSaysSo() {
        var r = ReceiptParser.parse("""
                some shop
                12.00
                88.50
                30.00
                """, TODAY);
        assertThat(r.totalMinor()).isEqualTo(8850);
        assertThat(r.totalFromLabel()).isFalse();
    }

    @Test
    void impossibleDatesAndGarbageAreLeftBlankRatherThanGuessed() {
        var r = ReceiptParser.parse("""
                ~~~ ## ~~~
                Date 31/02/2026
                printed 01/01/1999
                """, TODAY);
        assertThat(r.date()).isNull();
        assertThat(r.totalMinor()).isNull();
        assertThat(ReceiptParser.parse(null, TODAY).totalMinor()).isNull();
        assertThat(ReceiptParser.parse("", TODAY).items()).isEmpty();
    }

    @Test
    void hugeInputIsCappedSoItCantSlowTheServer() {
        String big = "TOTAL 10.00\n" + "x".repeat(500_000);
        var r = ReceiptParser.parse(big, TODAY);
        assertThat(r.totalMinor()).isEqualTo(1000);
        assertThat(r.text().length()).isLessThanOrEqualTo(4000);
    }

    @Test
    void dropsPackSizesInBracketsFromItemNames() {
        var r = ReceiptParser.parse("""
                FRESH BASKET SUPERMARKET
                Eggs (12)            96.00
                Coke (Diet)          40.00
                Bread (               45.00
                Grand Total         181.00
                """, TODAY);
        assertThat(r.items()).extracting(ReceiptParser.Item::name).containsExactly("Eggs", "Coke (Diet)", "Bread");
    }
}
