package policypulse;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * Lapse risk report: ACTIVE policies whose next unpaid installment falls due
 * within the next N days from asOf. If that installment is not paid, the policy
 * enters its grace period the day after the due date (projectedGraceStart).
 */
public final class LapseRiskReport {
    public record Entry(String policyId, String holderName, LocalDate nextDueDate,
                        LocalDate projectedGraceStart, long amountDueCents) {}

    private LapseRiskReport() {}

    public static List<Entry> generate(Collection<Policy> policies, LocalDate asOf, int horizonDays) {
        if (asOf == null) throw new IllegalArgumentException("asOf date is required");
        if (horizonDays < 0) throw new IllegalArgumentException("horizon days must be >= 0");
        LocalDate horizon = asOf.plusDays(horizonDays);
        List<Entry> out = new ArrayList<>();
        for (Policy p : policies) {
            if (p.status() != PolicyStatus.ACTIVE) continue;
            PremiumSchedule.Installment next = p.nextUnpaidInstallment();
            if (next == null) continue;
            if (!next.dueDate().isBefore(asOf) && !next.dueDate().isAfter(horizon)) {
                out.add(new Entry(p.id(), p.holderName(), next.dueDate(), next.dueDate().plusDays(1), next.amountCents()));
            }
        }
        out.sort(Comparator.comparing(Entry::nextDueDate).thenComparing(Entry::policyId));
        return List.copyOf(out);
    }
}
