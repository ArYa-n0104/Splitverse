package app.splitmint.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

import app.splitmint.live.LiveHub;
import app.splitmint.scan.TesseractOcr;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** Round two: UPI settle-up, reminders, insights, live updates and receipt scanning, through the real HTTP API. */
class EnhancementsApiTest extends ItBase {
    @Autowired LiveHub hub;
    @Autowired TesseractOcr ocr;

    String table(User owner, User... others) {
        return owner.c().post("/api/groups", Map.of("name", "Flat " + tag, "defaultCurrency", "INR",
                        "members", java.util.Arrays.stream(others).map(u -> Map.of("email", u.email())).toList()))
                .body().get("group").get("id").asString();
    }

    @Test
    void upiIdNeedsThePasswordAndPayLinksStayAmongPeopleWhoShareATable() {
        User a = signUp("Asha"), b = signUp("Bilal"), x = signUp("Xena");
        String g = table(a, b);

        assertThat(a.c().put("/api/me/upi", Map.of("upiId", "asha@okbank")).status()).isEqualTo(400);
        assertThat(a.c().put("/api/me/upi", Map.of("upiId", "asha@okbank", "password", "not it")).body().get("code").asString())
                .isEqualTo("wrong_password");
        assertThat(a.c().put("/api/me/upi", Map.of("upiId", "not a upi id", "password", PW)).body().get("code").asString())
                .isEqualTo("invalid_upi_id");
        assertThat(a.c().put("/api/me/upi", Map.of("upiId", " Asha.K@OkBank ", "password", PW)).body().get("upiId").asString())
                .isEqualTo("asha.k@okbank");
        assertThat(a.c().get("/api/me").body().get("upiId").asString()).isEqualTo("asha.k@okbank");

        // A tablemate can get a pay link; the UPI ID is percent-encoded into a upi:// URI.
        JsonNode link = b.c().get("/api/upi/pay-link?to=" + a.id() + "&amountMinor=45050&groupId=" + g).body();
        assertThat(link.get("uri").asString())
                .isEqualTo("upi://pay?pa=asha.k%40okbank&pn=Asha&am=450.50&cu=INR&tn=Splitmint%3A%20Flat%20" + tag);
        // A stranger can't learn the UPI ID or even that the person exists.
        assertThat(x.c().get("/api/upi/pay-link?to=" + a.id() + "&amountMinor=100").status()).isEqualTo(404);
        assertThat(x.c().get("/api/upi/pay-link?to=" + a.id() + "&amountMinor=100&groupId=" + g).status()).isEqualTo(404);
        // Someone without a UPI ID, and amounts over the usual UPI cap, are refused clearly.
        assertThat(a.c().get("/api/upi/pay-link?to=" + b.id() + "&amountMinor=100&groupId=" + g).body().get("code").asString())
                .isEqualTo("no_upi_id");
        assertThat(b.c().get("/api/upi/pay-link?to=" + a.id() + "&amountMinor=10000001&groupId=" + g).body().get("code").asString())
                .isEqualTo("upi_limit");
        // The change is mailed to the owner and can be removed again.
        verify(mail, timeout(2000)).send(eq(a.email()), startsWith("Your UPI ID"), anyString());
        assertThat(a.c().put("/api/me/upi", Map.of("upiId", "", "password", PW)).status()).isEqualTo(200);
        assertThat(a.c().get("/api/me").body().get("upiId")).isNull();
    }

    @Test
    void remindersOnlyGoForRealDebtsWithACoolDownAndAnOptOut() {
        User a = signUp("Asha"), b = signUp("Bilal"), c = signUp("Chen");
        String g = table(a, b, c);
        a.c().post("/api/expenses", expense(g, a.id(), List.of(a.id(), b.id(), c.id()), 90000));

        assertThat(b.c().post("/api/reminders", Map.of("toUserId", a.id(), "groupId", g)).body().get("code").asString())
                .isEqualTo("nothing_owed");
        JsonNode sent = a.c().post("/api/reminders", Map.of("toUserId", b.id(), "groupId", g)).body();
        assertThat(sent.get("owed").asString()).isEqualTo("INR 300.00");
        assertThat(sent.get("emailed").asBoolean()).isTrue();
        verify(mail, timeout(2000)).send(eq(b.email()), eq("A friendly reminder from Asha"), anyString());
        ApiClient.Res again = a.c().post("/api/reminders", Map.of("toUserId", b.id(), "groupId", g));
        assertThat(again.status()).isEqualTo(429);
        assertThat(again.body().get("code").asString()).isEqualTo("reminder_cooldown");
        // The reminder shows in Bilal's activity.
        assertThat(b.c().get("/api/activity").body().toString()).contains("a reminder about INR 300.00");

        // Chen turns reminder emails off: the reminder is still recorded in the app, but no email goes out.
        assertThat(c.c().patch("/api/me", Map.of("reminderEmails", false)).status()).isEqualTo(200);
        assertThat(a.c().post("/api/reminders", Map.of("toUserId", c.id(), "groupId", g)).body().get("emailed").asBoolean()).isFalse();
        verify(mail, after(500).never()).send(eq(c.email()), startsWith("A friendly reminder"), anyString());
    }

    @Test
    void insightsAddUpAndStayInsideTheTable() {
        User a = signUp("Asha"), b = signUp("Bilal"), x = signUp("Xena");
        String g = table(a, b);
        String today = LocalDate.now().toString();
        var e1 = expense(g, a.id(), List.of(a.id(), b.id()), 1000);
        e1.put("date", today);
        var e2 = expense(g, b.id(), List.of(a.id(), b.id()), 600);
        e2.put("date", today);
        e2.put("category", "groceries");
        a.c().post("/api/expenses", e1);
        a.c().post("/api/expenses", e2);
        // A settle-up payment is not spending, so it must not show in insights.
        assertThat(b.c().post("/api/payments", Map.of("groupId", g, "fromUserId", b.id(), "toUserId", a.id(),
                "amountMinor", 200, "currency", "INR", "date", today)).status()).isEqualTo(201);

        JsonNode ins = a.c().get("/api/insights?groupId=" + g + "&months=3").body();
        assertThat(ins.get("totalMinor").asLong()).isEqualTo(1600);
        assertThat(ins.get("myShareMinor").asLong()).isEqualTo(800);
        assertThat(ins.get("byMonth")).hasSize(3);
        assertThat(ins.get("byMonth").get(2).get("totalMinor").asLong()).isEqualTo(1600);
        assertThat(ins.get("byCategory").get(0).get("category").asString()).isEqualTo("food");
        assertThat(ins.get("byPerson").toString()).contains("\"paidMinor\":1000").contains("\"paidMinor\":600");

        JsonNode mine = b.c().get("/api/insights").body();
        assertThat(mine.get("myShareMinor").asLong()).isEqualTo(800);
        assertThat(x.c().get("/api/insights?groupId=" + g).status()).isEqualTo(404);
        assertThat(a.c().get("/api/insights?months=99").status()).isEqualTo(400);
    }

    @Test
    void liveUpdatesReachTablematesAndStopWhenTheSessionEnds() throws Exception {
        User a = signUp("Asha"), b = signUp("Bilal"), x = signUp("Xena");
        String g = table(a, b);
        var bLines = new LinkedBlockingQueue<String>();
        var xLines = new LinkedBlockingQueue<String>();
        b.c().stream("/api/events", bLines);
        x.c().stream("/api/events", xLines);
        assertThat(waitFor(bLines, "event:ready", 5)).isTrue();
        assertThat(waitFor(xLines, "event:ready", 5)).isTrue();
        assertThat(client().get("/api/events").status()).isEqualTo(401);

        String e = a.c().post("/api/expenses", expense(g, a.id(), List.of(a.id(), b.id()), 500)).body().get("id").asString();
        assertThat(waitFor(bLines, e, 5)).as("Bilal hears about the new expense").isTrue();
        assertThat(waitFor(xLines, "event:change", 1)).as("an outsider hears nothing").isFalse();

        // Signing out ends the session; the next heartbeat closes that browser's stream.
        b.c().post("/api/auth/logout", null);
        hub.heartbeat();
        assertThat(waitFor(bLines, "<closed>", 5)).isTrue();
    }

    @Test
    void scanningReadsABillAndRefusesFilesItCantRead() throws Exception {
        User a = signUp("Asha");
        assertThat(a.c().upload("/api/receipts/scan", "r.pdf", "application/pdf", "%PDF-1.4\n%%EOF".getBytes()).status()).isEqualTo(415);
        assertThat(a.c().upload("/api/receipts/scan", "r.png", "image/png", "<svg onload=alert(1)>".getBytes()).status()).isEqualTo(415);
        Assumptions.assumeTrue(ocr.available(), "tesseract is not installed here");

        assertThat(a.c().get("/api/receipts/scan/status").body().get("enabled").asBoolean()).isTrue();
        ApiClient.Res r = a.c().upload("/api/receipts/scan", "bill.png", "image/png", renderBill());
        assertThat(r.status()).isEqualTo(200);
        JsonNode d = r.body();
        assertThat(d.get("totalMinor").asLong()).isEqualTo(21316);
        assertThat(d.get("totalFromLabel").asBoolean()).isTrue();
        assertThat(d.get("merchant").asString()).isEqualTo("Fresh Basket Supermarket");
        assertThat(d.get("date").asString()).isEqualTo("2026-11-12");
        assertThat(d.get("currency").asString()).isEqualTo("INR");
        assertThat(d.get("category").asString()).isEqualTo("groceries");
        assertThat(d.get("items").toString()).contains("Bread").contains("4500");
    }

    /** A plain, printed-looking bill, drawn the way a thermal printer would lay it out. */
    static byte[] renderBill() throws Exception {
        String[] lines = {"FRESH BASKET SUPERMARKET", "MG Road, Pune", "GSTIN 27ABCDE1234F1Z5", "Date: 12/11/2026  Time: 18:42",
                "", "Milk 1L              62.00", "Bread                45.00", "Eggs (12)            96.00",
                "", "Sub Total           203.00", "CGST 2.5%             5.08", "SGST 2.5%             5.08",
                "Grand Total         213.16", "", "Thank you, visit again"};
        BufferedImage img = new BufferedImage(900, 60 + lines.length * 48, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, img.getWidth(), img.getHeight());
        g.setColor(Color.BLACK);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 30));
        for (int i = 0; i < lines.length; i++) g.drawString(lines[i], 40, 60 + i * 48);
        g.dispose();
        var out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    static boolean waitFor(LinkedBlockingQueue<String> lines, String needle, int seconds) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (System.nanoTime() < end) {
            String l = lines.poll(100, TimeUnit.MILLISECONDS);
            if (l != null && l.contains(needle)) return true;
        }
        return false;
    }
}
