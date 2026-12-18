package app.splitmint.expenses;

import app.splitmint.expenses.ExpenseDtos.*;
import app.splitmint.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api")
public class ExpenseController {
    private final ExpenseService expenses;

    public ExpenseController(ExpenseService expenses) { this.expenses = expenses; }

    public record CommentRequest(@Size(max = 1000) String body) {}

    @GetMapping("/expenses")
    public ExpensePage list(@RequestParam(required = false) UUID groupId, @RequestParam(required = false) UUID friendId,
                            @RequestParam(defaultValue = "false") boolean includeDeleted, @RequestParam(defaultValue = "0") int page) {
        return expenses.list(CurrentUser.id(), groupId, friendId, includeDeleted, page);
    }

    /**
     * Create an expense. Send an Idempotency-Key header (any unique string per form submit) and a
     * retried request - double click, flaky network - returns the first expense instead of a duplicate.
     */
    @PostMapping("/expenses")
    public ResponseEntity<ExpenseDetail> create(@Valid @RequestBody ExpenseRequest r,
                                                @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        UUID me = CurrentUser.id();
        String k = cleanKey(key);
        if (k != null) {
            var existing = expenses.findByIdempotencyKey(me, k);
            if (existing.isPresent()) return ResponseEntity.ok(expenses.get(me, existing.get()));
        }
        UUID id;
        try {
            id = expenses.create(me, r, k);
        } catch (DuplicateKeyException race) {   // two identical requests raced; the other one won
            id = expenses.findByIdempotencyKey(me, k).orElseThrow(() -> race);
            return ResponseEntity.ok(expenses.get(me, id));
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(expenses.get(me, id));
    }

    @GetMapping("/expenses/{id}")
    public ExpenseDetail get(@PathVariable UUID id) { return expenses.get(CurrentUser.id(), id); }

    /** 200 with the edited expense, or 202 when the table needs someone else to approve the edit first. */
    @PutMapping("/expenses/{id}")
    public ResponseEntity<ExpenseDetail> update(@PathVariable UUID id, @Valid @RequestBody ExpenseRequest r) {
        PendingChange held = expenses.update(CurrentUser.id(), id, r);
        return ResponseEntity.status(held == null ? HttpStatus.OK : HttpStatus.ACCEPTED).body(expenses.get(CurrentUser.id(), id));
    }

    /** 204 once deleted, or 202 with the expense when the delete waits for approval. */
    @DeleteMapping("/expenses/{id}")
    public ResponseEntity<ExpenseDetail> delete(@PathVariable UUID id) {
        PendingChange held = expenses.delete(CurrentUser.id(), id);
        if (held == null) return ResponseEntity.noContent().build();
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(expenses.get(CurrentUser.id(), id));
    }

    @GetMapping("/expenses/{id}/history")
    public History history(@PathVariable UUID id) { return expenses.history(CurrentUser.id(), id); }

    @GetMapping("/groups/{groupId}/changes")
    public ChangeList changes(@PathVariable UUID groupId) { return expenses.changes(CurrentUser.id(), groupId); }

    public record DecisionResult(String status) {}

    @PostMapping("/changes/{id}/approve")
    public DecisionResult approve(@PathVariable UUID id) { return new DecisionResult(expenses.decide(CurrentUser.id(), id, true)); }

    /** Turns a change down, or cancels it when the person who asked for it calls this. */
    @PostMapping("/changes/{id}/reject")
    public DecisionResult reject(@PathVariable UUID id) { return new DecisionResult(expenses.decide(CurrentUser.id(), id, false)); }

    @PostMapping("/expenses/{id}/restore")
    public ExpenseDetail restore(@PathVariable UUID id) {
        expenses.restore(CurrentUser.id(), id);
        return expenses.get(CurrentUser.id(), id);
    }

    @PostMapping("/payments")
    public ResponseEntity<ExpenseDetail> pay(@Valid @RequestBody PaymentRequest r,
                                             @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        UUID me = CurrentUser.id();
        String k = cleanKey(key);
        if (k != null) {
            var existing = expenses.findByIdempotencyKey(me, k);
            if (existing.isPresent()) return ResponseEntity.ok(expenses.get(me, existing.get()));
        }
        try {
            UUID id = expenses.recordPayment(me, r, k);
            return ResponseEntity.status(HttpStatus.CREATED).body(expenses.get(me, id));
        } catch (DuplicateKeyException race) {
            return ResponseEntity.ok(expenses.get(me, expenses.findByIdempotencyKey(me, k).orElseThrow(() -> race)));
        }
    }

    @GetMapping("/payments/pending")
    public List<PendingPayment> pending() { return expenses.pendingPayments(CurrentUser.id()); }

    public record AnswerRequest(boolean arrived) {}

    @PostMapping("/payments/{id}/answer")
    public ExpenseDetail answer(@PathVariable UUID id, @RequestBody AnswerRequest r) {
        expenses.answerPayment(CurrentUser.id(), id, r.arrived());
        return expenses.get(CurrentUser.id(), id);
    }

    @PostMapping("/expenses/{id}/comments")
    public ExpenseDetail comment(@PathVariable UUID id, @Valid @RequestBody CommentRequest r) {
        expenses.addComment(CurrentUser.id(), id, r.body());
        return expenses.get(CurrentUser.id(), id);
    }

    @DeleteMapping("/comments/{id}")
    public ResponseEntity<Void> deleteComment(@PathVariable UUID id) {
        expenses.deleteComment(CurrentUser.id(), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(value = "/expenses/{id}/receipt", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ExpenseDetail upload(@PathVariable UUID id, @RequestParam("file") MultipartFile file) throws IOException {
        if (file.getSize() > ReceiptStorage.MAX_BYTES)
            throw new app.splitmint.common.ApiException(HttpStatus.CONTENT_TOO_LARGE, "file_too_large", "Files can be at most 5 MB");
        expenses.attachReceipt(CurrentUser.id(), id, file.getBytes());
        return expenses.get(CurrentUser.id(), id);
    }

    /** Served only to people who can see the expense, with headers that stop it running as a page. */
    @GetMapping("/expenses/{id}/receipt")
    public ResponseEntity<byte[]> receipt(@PathVariable UUID id) {
        ExpenseService.ReceiptFile f = expenses.receipt(CurrentUser.id(), id);
        boolean pdf = f.contentType().equals("application/pdf");
        String ext = pdf ? "pdf" : f.contentType().equals("image/png") ? "png" : "jpg";
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(f.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, (pdf ? ContentDisposition.attachment() : ContentDisposition.inline())
                        .filename("receipt." + ext).build().toString())
                .header("Content-Security-Policy", "default-src 'none'; img-src 'self'; style-src 'unsafe-inline'; sandbox")
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore())
                .body(f.data());
    }

    @DeleteMapping("/expenses/{id}/receipt")
    public ResponseEntity<Void> deleteReceipt(@PathVariable UUID id) {
        expenses.removeReceipt(CurrentUser.id(), id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/search")
    public ExpensePage search(@RequestParam String q) { return expenses.search(CurrentUser.id(), q); }

    private static String cleanKey(String key) {
        if (key == null || key.isBlank()) return null;
        if (key.length() > 80 || !key.matches("[A-Za-z0-9_\\-:.]+"))
            throw app.splitmint.common.ApiException.badRequest("bad_idempotency_key", "Invalid Idempotency-Key");
        return key;
    }
}
