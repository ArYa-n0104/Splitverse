package app.splitmint.live;

import java.util.List;
import java.util.UUID;

/** "Something you can see changed." Carries ids only: clients refetch through the normal, access-checked API. */
public record LiveEvent(List<UUID> userIds, String type, UUID groupId, UUID expenseId) {}
