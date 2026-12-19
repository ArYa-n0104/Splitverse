package app.splitmint.expenses;

import app.splitmint.people.UserSummary;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public final class ExpenseDtos {
    private ExpenseDtos() {}

    public record PayerDto(@NotNull UUID userId, long amountMinor) {}
    public record ShareDto(@NotNull UUID userId, Long value) {}

    public record ExpenseRequest(
            UUID groupId,
            @NotBlank @Size(max = 140) String description,
            @Size(max = 32) String category,
            @NotBlank @Size(min = 3, max = 3) String currency,
            @Positive long totalMinor,
            @NotNull LocalDate date,
            @Size(max = 1000) String notes,
            @NotNull SplitType splitType,
            @NotEmpty @Size(max = 100) List<@Valid PayerDto> payers,
            @NotEmpty @Size(max = 100) List<@Valid ShareDto> shares,
            String repeat,
            Long version,
            @Valid Conversion conversion) {}

    /**
     * Trip mode: the amounts above are already in the table's currency; this says what they were before,
     * and the rate used (table-currency units for one unit of the original currency).
     */
    public record Conversion(@NotBlank @Size(min = 3, max = 3) String currency, @Positive long totalMinor,
                             @NotBlank @Size(max = 24) String rate, LocalDate rateDate, @Size(max = 16) String source) {}

    public record PaymentRequest(
            UUID groupId,
            @NotNull UUID fromUserId,
            @NotNull UUID toUserId,
            @NotBlank @Size(min = 3, max = 3) String currency,
            @Positive long amountMinor,
            LocalDate date,
            @Size(max = 1000) String notes,
            String method) {}

    public record Line(UUID userId, long amountMinor, Long inputValue) {}

    public record ExpenseSummary(UUID id, String kind, String description, String category, String currency,
                                 long totalMinor, LocalDate date, UUID groupId, String groupName,
                                 List<UUID> payerIds, long myPaid, long myOwed, boolean hasReceipt,
                                 int commentCount, String repeat, OffsetDateTime deletedAt,
                                 String paymentStatus) {}

    public record Comment(UUID id, UUID authorId, String body, OffsetDateTime createdAt, boolean mine) {}

    public record ReceiptInfo(String contentType, long sizeBytes) {}

    public record ExpenseDetail(UUID id, String kind, String description, String category, String currency,
                                long totalMinor, LocalDate date, String notes, SplitType splitType,
                                UUID groupId, String groupName, List<Line> payers, List<Line> shares,
                                String repeat, LocalDate nextRepeatOn, UUID recurringSourceId,
                                ReceiptInfo receipt, List<Comment> comments, UUID createdBy,
                                OffsetDateTime createdAt, OffsetDateTime updatedAt, OffsetDateTime deletedAt,
                                long version, List<UserSummary> people,
                                String paymentMethod, String paymentStatus, PendingChange pendingChange,
                                Conversion conversion) {}

    /** A change to an expense that waits for someone else's approval. */
    public record PendingChange(UUID id, UUID expenseId, String description, String kind, UUID requestedBy,
                                OffsetDateTime requestedAt, List<String> changes, boolean canDecide, boolean mine) {}

    public record HistoryEntry(long version, String action, UUID changedBy, UUID approvedBy, OffsetDateTime changedAt,
                               List<String> changes) {}

    public record History(List<HistoryEntry> entries, List<UserSummary> people) {}

    public record ChangeList(List<PendingChange> changes, List<UserSummary> people) {}

    public record PendingPayment(UUID id, UUID groupId, String groupName, String currency, long amountMinor, LocalDate date,
                                 UUID fromUserId, UUID toUserId, String status, OffsetDateTime createdAt,
                                 String fromName, String toName) {}

    public record ExpensePage(List<ExpenseSummary> items, List<UserSummary> people, boolean hasMore) {}
}
