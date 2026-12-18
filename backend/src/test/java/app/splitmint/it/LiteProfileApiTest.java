package app.splitmint.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;
import java.util.Random;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The "lite" profile used on Render's free plan: receipts in the database, smaller photos, a cap, and a ping that skips the database. */
@ActiveProfiles("lite")
class LiteProfileApiTest extends ItBase {

    @DynamicPropertySource
    static void lite(DynamicPropertyRegistry r) {
        r.add("splitmint.secure-cookies", () -> "false");     // the test client talks plain http
        r.add("splitmint.receipts.max-total-mb", () -> "1");
    }

    @Autowired JdbcClient jdbc;

    @BeforeEach
    void emptyReceipts() { jdbc.sql("DELETE FROM receipt_blobs").update(); }

    @Test
    void keepsReceiptsInTheDatabaseScaledDownAndCapped() throws Exception {
        User a = signUp("Asha"), b = signUp("Bilal");
        a.c().post("/api/friends", Map.of("email", b.email()));
        String e = a.c().post("/api/expenses", expense(null, a.id(), List.of(a.id(), b.id()), 900)).body().get("id").asString();

        assertThat(a.c().upload("/api/expenses/" + e + "/receipt", "r.png", "image/png", png(2400, 1200, false)).status()).isEqualTo(200);
        assertThat(jdbc.sql("SELECT count(*) FROM receipt_blobs").query(Long.class).single()).isEqualTo(1);
        byte[] back = b.c().get("/api/expenses/" + e + "/receipt").raw().body();
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(back));
        assertThat(img.getWidth()).isEqualTo(1600);
        assertThat(img.getHeight()).isEqualTo(800);

        // Past the 1 MB cap, a new receipt is refused with a clear message and nothing is stored.
        String e2 = a.c().post("/api/expenses", expense(null, a.id(), List.of(a.id(), b.id()), 500)).body().get("id").asString();
        ApiClient.Res full = a.c().upload("/api/expenses/" + e2 + "/receipt", "noise.png", "image/png", png(900, 700, true));
        assertThat(full.status()).isEqualTo(507);
        assertThat(full.body().get("message").asString()).contains("Receipt space");
        assertThat(jdbc.sql("SELECT count(*) FROM receipt_blobs").query(Long.class).single()).isEqualTo(1);
        assertThat(a.c().get("/api/expenses/" + e2).status()).isEqualTo(200);   // the expense itself is fine
    }

    @Test
    void keepAlivePingAnswersWithoutSigningIn() {
        ApiClient.Res r = client().get("/actuator/health/liveness");
        assertThat(r.status()).isEqualTo(200);
        assertThat(new String(r.raw().body())).contains("UP");
        assertThat(String.valueOf(r.raw().headers().allValues("Set-Cookie"))).doesNotContain("SESSION");
    }

    static byte[] png(int w, int h, boolean noise) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        if (noise) {
            Random rnd = new Random(42);
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) img.setRGB(x, y, rnd.nextInt(0xffffff));
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }
}
