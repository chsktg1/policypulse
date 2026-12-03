package policypulse;

import java.time.LocalDate;
import java.util.List;

/**
 * Payment retry schedule: exactly 3 attempts after a failed payment,
 * at fixed backoff offsets of +1, +3 and +7 days from the failure date
 * (intervals of 1, 2 and 4 days between attempts).
 */
public final class RetrySchedule {
    public static final List<Integer> BACKOFF_DAYS = List.of(1, 3, 7);
    public static final int MAX_ATTEMPTS = 3;

    private RetrySchedule() {}

    public static List<LocalDate> generate(LocalDate firstFailureDate) {
        if (firstFailureDate == null) throw new IllegalArgumentException("failure date is required");
        return BACKOFF_DAYS.stream().map(firstFailureDate::plusDays).toList();
    }
}
