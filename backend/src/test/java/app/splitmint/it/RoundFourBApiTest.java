package app.splitmint.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Round four, part two: why do I owe this, edit history and approval, and importing a Splitwise export. */
class RoundFourBApiTest extends ItBase {

    String table(User owner, User... others) {
        return owner.c().post("/api/groups", Map.of("name", "Flat " + tag, "defaultCurrency", "INR",
                        "members", java.util.Arrays.stream(others).map(u -> Map.of("email", u.email())).toList()))
                .body().get("group").get("id").asString();
    }

    @Test
    void explainsEveryExpenseAndPaymentBehindABalance() {
        User a = signUp("Asha"), b = signUp("Bilal"), c = signUp("Chen"), x = signUp("Xena");
        String g = table(a, b, c);
        a.c().post("/api/expenses", expense(g, a.id(), List.of(a.id(), b.id(), c.id()), 30000));   // Bilal owes Asha 100
        Map<String, Object> e2 = expense(g, b.id(), List.of(a.id(), b.id()), 6000);                  // Asha owes Bilal 30
        e2.put("description", "Chai");
        b.c().post("/api/expenses", e2);
        b.c().post("/api/payments", Map.of("groupId", g, "fromUserId", b.id(), "toUserId", a.id(), "amountMinor", 2000,
                "currency", "INR", "method", "UPI"));                                                 // waits for Asha

        JsonNode ex = a.c().get("/api/balances/explain?with=" + b.id()).body();
        assertThat(ex.get("lines").size()).isEqualTo(2);
        assertThat(ex.get("lines").get(0).get("description").asString()).isEqualTo("Dinner");
        assertThat(ex.get("lines").get(0).get("amountMinor").asLong()).isEqualTo(10000);
        assertThat(ex.get("lines").get(1).get("amountMinor").asLong()).isEqualTo(-3000);
        assertThat(ex.get("lines").get(1).get("runningMinor").asLong()).isEqualTo(7000);
        assertThat(ex.get("total").get(0).get("amount").asLong()).isEqualTo(7000);
        assertThat(ex.get("notCounted").get(0).get("status").asString()).isEqualTo("PENDING");
        assertThat(ex.get("simplifiedGroups").get(0).get("id").asString()).isEqualTo(g);
        // From Bilal's side the signs flip.
        assertThat(b.c().get("/api/balances/explain?with=" + a.id() + "&groupId=" + g).body().get("total").get(0).get("amount").asLong())
                .isEqualTo(-7000);
        // Strangers learn nothing.
        assertThat(x.c().get("/api/balances/explain?with=" + a.id()).status()).isEqualTo(404);
        assertThat(x.c().get("/api/balances/explain?with=" + a.id() + "&groupId=" + g).status()).isEqualTo(404);
    }

    @Test
    void keepsAFullEditHistoryAndTellsEveryoneAffected() {
        User a = signUp("Asha"), b = signUp("Bilal"), c = signUp("Chen");
        JsonNode created = a.c().post("/api/friends", Map.of("email", b.email())).body();
        a.c().post("/api/friends", Map.of("email", c.email()));
        Map<String, Object> e = expense(null, a.id(), List.of(a.id(), b.id()), 60000);
        e.remove("groupId");
        JsonNode exp = a.c().post("/api/expenses", e).body();
        String id = exp.get("id").asString();

        e.put("totalMinor", 90000);
        e.put("payers", List.of(Map.of("userId", a.id(), "amountMinor", 90000)));
        e.put("shares", List.of(Map.of("userId", a.id()), Map.of("userId", c.id())));
        e.put("version", exp.get("version").asLong());
        assertThat(a.c().put("/api/expenses/" + id, e).status()).isEqualTo(200);

        JsonNode h = a.c().get("/api/expenses/" + id + "/history").body();
        assertThat(h.get("entries").get(0).get("action").asString()).isEqualTo("EDITED");
        String changes = h.get("entries").get(0).get("changes").toString();
        assertThat(changes).contains("Amount: INR 600.00 → INR 900.00").contains("Bilal taken out of the split").contains("Chen added to the split");
        assertThat(h.get("entries").get(1).get("action").asString()).isEqualTo("ADDED");
        // Bilal was taken out, and still hears about it.
        assertThat(b.c().get("/api/activity").body().toString()).contains("Bilal taken out of the split");
        assertThat(created).isNotNull();
    }

    @Test
    void editsCanRequireApprovalFromSomeoneElseWhoIsAffected() {
        User a = signUp("Asha"), b = signUp("Bilal"), c = signUp("Chen"), x = signUp("Xena");
        String g = table(a, b, c);
        JsonNode exp = a.c().post("/api/expenses", expense(g, a.id(), List.of(a.id(), b.id()), 60000)).body();
        String id = exp.get("id").asString();

        // Only the table's owner can switch the approval rule.
        assertThat(b.c().patch("/api/groups/" + g, Map.of("editApproval", true)).status()).isEqualTo(403);
        assertThat(a.c().patch("/api/groups/" + g, Map.of("editApproval", true)).body().get("group").get("editApproval").asBoolean()).isTrue();

        Map<String, Object> e = expense(g, a.id(), List.of(a.id(), b.id()), 90000);
        e.put("version", exp.get("version").asLong());
        var held = b.c().put("/api/expenses/" + id, e);
        assertThat(held.status()).isEqualTo(202);
        String cr = held.body().get("pendingChange").get("id").asString();
        assertThat(held.body().get("totalMinor").asLong()).isEqualTo(60000);      // unchanged for now
        assertThat(held.body().get("pendingChange").get("changes").toString()).contains("INR 600.00 → INR 900.00");
        assertThat(held.body().get("pendingChange").get("mine").asBoolean()).isTrue();
        assertThat(a.c().get("/api/activity").body().toString()).contains("Bilal asked to change");
        assertThat(a.c().get("/api/groups/" + g + "/changes").body().get("changes").get(0).get("canDecide").asBoolean()).isTrue();
        // Chen isn't in the expense and isn't the owner, so can't decide.
        assertThat(c.c().get("/api/groups/" + g + "/changes").body().get("changes").get(0).get("canDecide").asBoolean()).isFalse();
        assertThat(c.c().post("/api/changes/" + cr + "/approve", Map.of()).status()).isEqualTo(403);
        assertThat(b.c().post("/api/changes/" + cr + "/approve", Map.of()).status()).isEqualTo(403);
        assertThat(x.c().post("/api/changes/" + cr + "/approve", Map.of()).status()).isEqualTo(404);
        // A second change can't pile up on top of the open one.
        assertThat(a.c().put("/api/expenses/" + id, e).body().get("code").asString()).isEqualTo("change_pending");

        assertThat(a.c().post("/api/changes/" + cr + "/approve", Map.of()).body().get("status").asString()).isEqualTo("APPROVED");
        JsonNode after = a.c().get("/api/expenses/" + id).body();
        assertThat(after.get("totalMinor").asLong()).isEqualTo(90000);
        JsonNode h = a.c().get("/api/expenses/" + id + "/history").body().get("entries").get(0);
        assertThat(h.get("changedBy").asString()).isEqualTo(b.id());
        assertThat(h.get("approvedBy").asString()).isEqualTo(a.id());

        // A delete waits too, and can be turned down.
        var del = b.c().delete("/api/expenses/" + id);
        assertThat(del.status()).isEqualTo(202);
        String dr = del.body().get("pendingChange").get("id").asString();
        assertThat(a.c().post("/api/changes/" + dr + "/reject", Map.of()).body().get("status").asString()).isEqualTo("REJECTED");
        JsonNode deletedAt = a.c().get("/api/expenses/" + id).body().get("deletedAt");
        assertThat(deletedAt == null || deletedAt.isNull()).isTrue();
        assertThat(b.c().get("/api/activity").body().toString()).contains("turned down");

        // The person who asked can cancel their own request.
        var del2 = b.c().delete("/api/expenses/" + id);
        String dr2 = del2.body().get("pendingChange").get("id").asString();
        assertThat(b.c().post("/api/changes/" + dr2 + "/reject", Map.of()).body().get("status").asString()).isEqualTo("CANCELLED");
    }

    static final String EXPORT = """
            Date,Description,Category,Cost,Currency,Asha Rao,Bilal,Chen,Dev
            2026-11-01,Groceries,Groceries,900.00,INR,600.00,-300.00,-300.00,0.00
            2026-11-02,"=HYPERLINK(""http://evil.example"",""click"")",Dining out,300.00,INR,-150.00,150.00,0.00,0.00
            2026-11-03,Payment,Payment,100.00,INR,-100.00,100.00,0.00,0.00
            2026-11-04,Own lunch,General,50.00,INR,0.00,0.00,0.00,0.00

            ,Total balance,,,INR,350.00,-50.00,-300.00,0.00
            """.replace("\n", "\r\n");

    @Test
    void importsASplitwiseExportOnlyAfterNamesAreMatched() {
        User a = signUp("Asha"), b = signUp("Bilal"), c = signUp("Chen"), x = signUp("Xena");
        String g = table(a, b, c);
        byte[] file = EXPORT.getBytes(StandardCharsets.UTF_8);

        JsonNode pv = a.c().upload("/api/imports/splitwise/preview?groupId=" + g, "export.csv", "text/csv", file).body();
        assertThat(pv.get("expenses").asInt()).isEqualTo(2);
        assertThat(pv.get("payments").asInt()).isEqualTo(1);
        assertThat(pv.get("skipped").asInt()).isEqualTo(1);
        assertThat(pv.get("totalsChecked").asBoolean()).isTrue();
        assertThat(pv.get("people").get(0).get("suggestedUserId").asString()).isEqualTo(a.id());   // "Asha Rao" -> Asha
        assertThat(pv.get("people").get(3).get("used").asBoolean()).isFalse();                     // Dev has no rows
        assertThat(pv.get("sample").get(1).get("description").asString()).startsWith("HYPERLINK(");
        // Nothing is saved by a preview.
        assertThat(a.c().get("/api/expenses?groupId=" + g).body().get("items").size()).isZero();
        assertThat(x.c().upload("/api/imports/splitwise/preview?groupId=" + g, "export.csv", "text/csv", file).status()).isEqualTo(404);

        String good = "{\"Asha Rao\":\"" + a.id() + "\",\"Bilal\":\"" + b.id() + "\",\"Chen\":\"" + c.id() + "\"}";
        assertThat(commit(a, g, file, "{\"Asha Rao\":\"" + a.id() + "\"}").body().get("code").asString()).isEqualTo("unmapped");
        assertThat(commit(a, g, file, good.replace(c.id(), x.id())).body().get("code").asString()).isEqualTo("not_member");
        assertThat(commit(a, g, file, good.replace(c.id(), b.id())).body().get("code").asString()).isEqualTo("mapped_twice");
        assertThat(commit(a, g, file, "not json").body().get("code").asString()).isEqualTo("invalid_mapping");

        JsonNode done = commit(a, g, file, good).body();
        assertThat(done.get("expenses").asInt()).isEqualTo(2);
        assertThat(done.get("payments").asInt()).isEqualTo(1);
        JsonNode net = a.c().get("/api/groups/" + g).body().get("net").get("INR");
        assertThat(net.get(a.id()).asLong()).isEqualTo(35000);
        assertThat(net.get(b.id()).asLong()).isEqualTo(-5000);
        assertThat(net.get(c.id()).asLong()).isEqualTo(-30000);
        String list = a.c().get("/api/expenses?groupId=" + g).body().toString();
        assertThat(list).doesNotContain("=HYPERLINK").contains("PAYMENT");
        assertThat(b.c().get("/api/activity").body().toString()).contains("from a Splitwise export");

        // The same file can't be imported twice.
        assertThat(commit(a, g, file, good).body().get("code").asString()).isEqualTo("already_imported");
        assertThat(a.c().upload("/api/imports/splitwise/preview?groupId=" + g, "export.csv", "text/csv", file).body()
                .get("alreadyImported").asBoolean()).isTrue();
    }

    @Test
    void rejectsFilesThatArentCleanSplitwiseExports() {
        User a = signUp("Asha"), b = signUp("Bilal");
        String g = table(a, b);
        for (String bad : List.of(
                "Name,Amount\r\nAsha,10\r\n",                                                                      // wrong header
                "Date,Description,Category,Cost,Currency,Asha,Bilal\r\n2026-11-01,\"Open,General,10.00,INR,5.00,-5.00\r\n",   // open quote
                "Date,Description,Category,Cost,Currency,Asha,Bilal\r\n2026-11-01,Tea,General,10.00,INR,5.00,-4.00\r\n",       // doesn't add up
                "Date,Description,Category,Cost,Currency,Asha,Bilal\r\n01/11/2026,Tea,General,10.00,INR,5.00,-5.00\r\n",       // not ISO
                "Date,Description,Category,Cost,Currency,Asha,Bilal\r\n2026-11-01,Tea,General,10.00,XXX,5.00,-5.00\r\n",       // currency
                "Date,Description,Category,Cost,Currency,Asha,Bilal\r\n2026-11-01,Tea,General,10.00,INR,5.001,-5.001\r\n",     // decimals
                "Date,Description,Category,Cost,Currency,Asha,Asha\r\n2026-11-01,Tea,General,10.00,INR,5.00,-5.00\r\n",        // same name twice
                "Date,Description,Category,Cost,Currency,Asha,Bilal\r\n2026-11-01,Tea,General,10.00,INR,=1+1,-5.00\r\n")) {   // formula as amount
            var r = a.c().upload("/api/imports/splitwise/preview?groupId=" + g, "export.csv", "text/csv", bad.getBytes(StandardCharsets.UTF_8));
            assertThat(r.status()).as(bad).isEqualTo(400);
            assertThat(r.body().get("code").asString()).as(bad).isEqualTo("import_invalid");
        }
        byte[] latin1 = "Date,Description,Category,Cost,Currency,Ren\u00e9,Bilal\r\n".getBytes(StandardCharsets.ISO_8859_1);
        assertThat(a.c().upload("/api/imports/splitwise/preview?groupId=" + g, "e.csv", "text/csv", latin1).body().get("code").asString())
                .isEqualTo("import_invalid");
        byte[] big = new byte[SplitwiseLimits.TWO_MB];
        java.util.Arrays.fill(big, (byte) 'a');
        assertThat(a.c().upload("/api/imports/splitwise/preview?groupId=" + g, "e.csv", "text/csv", big).status()).isEqualTo(400);
    }

    private static final class SplitwiseLimits { static final int TWO_MB = 2 * 1024 * 1024; }

    private ApiClient.Res commit(User u, String g, byte[] file, String mapping) {
        return u.c().upload("/api/imports/splitwise/commit?groupId=" + g, "export.csv", "text/csv", file, Map.of("mapping", mapping));
    }
}
