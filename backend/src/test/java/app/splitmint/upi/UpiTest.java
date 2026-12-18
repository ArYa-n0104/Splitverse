package app.splitmint.upi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.splitmint.common.ApiException;
import org.junit.jupiter.api.Test;

class UpiTest {
    @Test
    void acceptsRealLookingUpiIdsAndNormalisesThem() {
        assertThat(Upi.normalizeVpa(" Meera.Iyer@OKHDFCBANK ")).isEqualTo("meera.iyer@okhdfcbank");
        assertThat(Upi.normalizeVpa("9876543210@ybl")).isEqualTo("9876543210@ybl");
        assertThat(Upi.normalizeVpa("")).isNull();
        assertThat(Upi.normalizeVpa(null)).isNull();
    }

    @Test
    void rejectsAnythingThatCouldSmuggleExtraParameters() {
        for (String bad : new String[] {"a@b", "meera@ok&am=1", "meera@ok bank", "meera", "@okbank", "meera@ok?x=1",
                "javascript:alert(1)", "meera@1bank", "m".repeat(70) + "@okbank"})
            assertThatThrownBy(() -> Upi.normalizeVpa(bad)).as(bad).isInstanceOf(ApiException.class);
    }

    @Test
    void buildsAnEncodedPayUri() {
        assertThat(Upi.payUri("meera@okbank", "Meera & Co", 123456, "Splitmint: Goa trip"))
                .isEqualTo("upi://pay?pa=meera%40okbank&pn=Meera%20%26%20Co&am=1234.56&cu=INR&tn=Splitmint%3A%20Goa%20trip");
        assertThat(Upi.payUri("meera@okbank", "M", 5, null)).isEqualTo("upi://pay?pa=meera%40okbank&pn=M&am=0.05&cu=INR");
    }

    @Test
    void namesAreClippedAndControlCharactersRemoved() {
        String uri = Upi.payUri("meera@okbank", "Line1\nLine2" + "x".repeat(80), 100, null);
        assertThat(uri).doesNotContain("%0A");
        assertThat(uri.substring(uri.indexOf("pn=") + 3, uri.indexOf("&am")).replace("%20", " ")).hasSize(50);
    }

    @Test
    void refusesZeroAndAmountsAboveTheUsualUpiCap() {
        assertThatThrownBy(() -> Upi.payUri("meera@okbank", "M", 0, null)).isInstanceOf(ApiException.class);
        assertThat(Upi.payUri("meera@okbank", "M", Upi.MAX_MINOR, null)).contains("am=100000.00");
        assertThatThrownBy(() -> Upi.payUri("meera@okbank", "M", Upi.MAX_MINOR + 1, null))
                .isInstanceOf(ApiException.class).hasMessageContaining("1,00,000");
    }
}
