package app.splitmint.expenses;

import app.splitmint.common.ApiException;
import java.time.LocalDate;

public enum Repeat {
    NONE, WEEKLY, FORTNIGHTLY, MONTHLY, YEARLY;

    public static Repeat parse(String s) {
        if (s == null || s.isBlank()) return NONE;
        try {
            return valueOf(s.toUpperCase());
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("invalid_repeat", "Unknown repeat interval");
        }
    }

    public LocalDate next(LocalDate d) {
        return switch (this) {
            case NONE -> null;
            case WEEKLY -> d.plusWeeks(1);
            case FORTNIGHTLY -> d.plusWeeks(2);
            case MONTHLY -> d.plusMonths(1);
            case YEARLY -> d.plusYears(1);
        };
    }
}
