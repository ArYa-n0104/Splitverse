package app.splitmint.expenses;

import app.splitmint.common.ApiException;
import java.util.List;

public final class Categories {
    public static final List<String> ALL = List.of("general", "food", "groceries", "rent", "utilities", "transport",
            "travel", "stay", "entertainment", "shopping", "health", "gifts", "education", "other");

    private Categories() {}

    public static String require(String c) {
        if (c == null || c.isBlank()) return "general";
        if (!ALL.contains(c)) throw ApiException.badRequest("invalid_category", "Unknown category");
        return c;
    }
}
