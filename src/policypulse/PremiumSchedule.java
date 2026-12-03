package policypulse;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Premium schedule with exact cent math.
 * Every installment except the last is annualPremiumCents / n (integer division).
 * The final installment absorbs the remainder, so the schedule always sums
 * exactly to the annual premium, even for odd cent amounts.
 */
public final class PremiumSchedule {
    public record Installment(int index, LocalDate dueDate, long amountCents) {}

    private PremiumSchedule() {}

    public static List<Installment> generate(long annualPremiumCents, BillingMode mode, LocalDate startDate) {
        if (annualPremiumCents <= 0) throw new IllegalArgumentException("annual premium must be positive");
        if (mode == null) throw new IllegalArgumentException("billing mode is required");
        if (startDate == null) throw new IllegalArgumentException("start date is required");
        int n = mode.installmentsPerYear();
        long base = annualPremiumCents / n;
        long remainder = annualPremiumCents - base * n; // 0 <= remainder < n
        List<Installment> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            long amount = (i == n - 1) ? base + remainder : base;
            out.add(new Installment(i, startDate.plusMonths((long) i * mode.monthsPerInstallment()), amount));
        }
        return List.copyOf(out);
    }

    public static long totalCents(List<Installment> schedule) {
        return schedule.stream().mapToLong(Installment::amountCents).sum();
    }
}
