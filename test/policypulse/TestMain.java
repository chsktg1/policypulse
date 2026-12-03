package policypulse;

import java.time.LocalDate;
import java.util.List;

/** Hand-rolled test harness (no JUnit / no external dependencies). Exits non-zero on any failure. */
public final class TestMain {
    private static int passed = 0;
    private static int failed = 0;

    private static void check(String name, boolean condition) {
        if (condition) { passed++; System.out.println("PASS " + name); }
        else { failed++; System.out.println("FAIL " + name); }
    }

    private static void expectThrows(String name, Class<? extends Exception> type, Runnable r) {
        try {
            r.run();
            check(name + " (expected " + type.getSimpleName() + ")", false);
        } catch (Exception e) {
            check(name, type.isInstance(e));
        }
    }

    private static Policy monthlyPolicy(String id) {
        return new Policy(id, "Test Holder", 120_000, BillingMode.MONTHLY, LocalDate.of(2026, 1, 1));
    }

    public static void main(String[] args) throws Exception {
        // --- Premium schedule: exact cent math in all 3 modes, odd cent amounts ---
        var monthly = PremiumSchedule.generate(100_001, BillingMode.MONTHLY, LocalDate.of(2026, 1, 1));
        check("monthly schedule has 12 installments", monthly.size() == 12);
        check("monthly schedule sums exactly to odd annual premium 100001", PremiumSchedule.totalCents(monthly) == 100_001);
        check("monthly final installment absorbs remainder (8338)", monthly.get(11).amountCents() == 8_338);
        check("monthly regular installments are 8333", monthly.get(0).amountCents() == 8_333 && monthly.get(10).amountCents() == 8_333);
        check("monthly due dates step monthly", monthly.get(1).dueDate().equals(LocalDate.of(2026, 2, 1))
                && monthly.get(11).dueDate().equals(LocalDate.of(2026, 12, 1)));

        var quarterly = PremiumSchedule.generate(99_999, BillingMode.QUARTERLY, LocalDate.of(2026, 1, 1));
        check("quarterly schedule has 4 installments", quarterly.size() == 4);
        check("quarterly schedule sums exactly to odd annual premium 99999", PremiumSchedule.totalCents(quarterly) == 99_999);
        check("quarterly final installment absorbs remainder (25002)", quarterly.get(3).amountCents() == 25_002);
        check("quarterly due dates step 3 months", quarterly.get(2).dueDate().equals(LocalDate.of(2026, 7, 1)));

        var annual = PremiumSchedule.generate(123_457, BillingMode.ANNUAL, LocalDate.of(2026, 1, 1));
        check("annual schedule has 1 installment", annual.size() == 1);
        check("annual schedule sums exactly to odd annual premium 123457", PremiumSchedule.totalCents(annual) == 123_457);

        var even = PremiumSchedule.generate(120_000, BillingMode.MONTHLY, LocalDate.of(2026, 1, 1));
        check("even monthly schedule sums exactly with zero remainder",
                PremiumSchedule.totalCents(even) == 120_000 && even.get(11).amountCents() == 10_000);

        // --- Missed payment moves to grace on the right day ---
        Policy grace = monthlyPolicy("G1");
        check("no grace on the due date itself", !grace.recordMissedPayment(LocalDate.of(2026, 1, 1))
                && grace.status() == PolicyStatus.ACTIVE);
        check("enters grace the day after the due date", grace.recordMissedPayment(LocalDate.of(2026, 1, 2))
                && grace.status() == PolicyStatus.GRACE_PERIOD);
        check("grace starts day after due date and lasts 30 days",
                grace.graceStartDate().equals(LocalDate.of(2026, 1, 2))
                        && grace.graceEndDate().equals(LocalDate.of(2026, 1, 31)));

        // --- Payment before grace end returns to active ---
        grace.recordPayment(10_000, LocalDate.of(2026, 1, 20));
        check("payment before grace end returns policy to ACTIVE", grace.status() == PolicyStatus.ACTIVE);
        check("grace payment advances paid installments", grace.paidInstallments() == 1);

        // --- Lapse after grace ends ---
        Policy lapsing = monthlyPolicy("L1");
        lapsing.recordMissedPayment(LocalDate.of(2026, 1, 2));
        lapsing.evaluate(LocalDate.of(2026, 1, 31));
        check("still in grace on the grace end date", lapsing.status() == PolicyStatus.GRACE_PERIOD);
        lapsing.evaluate(LocalDate.of(2026, 2, 1));
        check("lapses the day after grace ends", lapsing.status() == PolicyStatus.LAPSED
                && lapsing.lapseDate().equals(LocalDate.of(2026, 2, 1)));

        // --- Reinstatement computes back premiums correctly ---
        check("back premiums due = Jan + Feb + Mar installments (30000) when reinstating Mar 15",
                lapsing.backPremiumsDueCents(LocalDate.of(2026, 3, 15)) == 30_000);
        long due = lapsing.reinstate(LocalDate.of(2026, 3, 15));
        check("reinstate returns back premiums due (30000)", due == 30_000);
        check("reinstated policy is ACTIVE with 3 installments paid",
                lapsing.status() == PolicyStatus.ACTIVE && lapsing.paidInstallments() == 3);

        // --- Retry schedule: exactly 3 attempts at fixed backoff ---
        List<LocalDate> retries = RetrySchedule.generate(LocalDate.of(2026, 1, 10));
        check("retry schedule has exactly 3 attempts", retries.size() == 3);
        check("retry attempts land at +1, +3 and +7 days", retries.equals(List.of(
                LocalDate.of(2026, 1, 11), LocalDate.of(2026, 1, 13), LocalDate.of(2026, 1, 17))));

        // --- Invalid state transitions are rejected ---
        Policy active = monthlyPolicy("I1");
        expectThrows("reinstate from ACTIVE is rejected", IllegalStateException.class,
                () -> active.reinstate(LocalDate.of(2026, 2, 1)));

        Policy lapsed = monthlyPolicy("I2");
        lapsed.recordMissedPayment(LocalDate.of(2026, 1, 2));
        lapsed.evaluate(LocalDate.of(2026, 2, 1));
        expectThrows("normal payment while LAPSED is rejected", IllegalStateException.class,
                () -> lapsed.recordPayment(10_000, LocalDate.of(2026, 2, 2)));
        expectThrows("reinstatement after the 90-day window is rejected", IllegalStateException.class,
                () -> lapsed.reinstate(LocalDate.of(2026, 5, 2)));
        expectThrows("second missed-payment record while LAPSED is rejected", IllegalStateException.class,
                () -> lapsed.recordMissedPayment(LocalDate.of(2026, 2, 2)));

        Policy terminated = monthlyPolicy("I3");
        terminated.recordMissedPayment(LocalDate.of(2026, 1, 2));
        terminated.evaluate(LocalDate.of(2026, 2, 1));
        terminated.evaluate(LocalDate.of(2026, 5, 2));
        check("lapsed policy terminates after the reinstatement window", terminated.status() == PolicyStatus.TERMINATED);
        expectThrows("payment while TERMINATED is rejected", IllegalStateException.class,
                () -> terminated.recordPayment(10_000, LocalDate.of(2026, 5, 3)));
        expectThrows("wrong payment amount is rejected", IllegalArgumentException.class,
                () -> monthlyPolicy("I4").recordPayment(9_999, LocalDate.of(2026, 1, 1)));

        // --- Lapse risk report ---
        Policy soon = monthlyPolicy("R1"); // next due 2026-01-01
        Policy mid = new Policy("R2", "Mid", 120_000, BillingMode.MONTHLY, LocalDate.of(2026, 1, 15)); // due Jan 15
        Policy far = new Policy("R3", "Far", 120_000, BillingMode.MONTHLY, LocalDate.of(2026, 3, 1)); // due Mar 1
        Policy inGrace = monthlyPolicy("R4");
        inGrace.recordMissedPayment(LocalDate.of(2026, 1, 2)); // not ACTIVE, excluded
        var report = LapseRiskReport.generate(List.of(soon, mid, far, inGrace), LocalDate.of(2026, 1, 1), 30);
        check("lapse risk report includes only ACTIVE policies due within 30 days", report.size() == 2
                && report.get(0).policyId().equals("R1") && report.get(1).policyId().equals("R2"));
        check("lapse risk entry projects grace start as due date + 1",
                report.get(0).projectedGraceStart().equals(LocalDate.of(2026, 1, 2))
                        && report.get(0).amountDueCents() == 10_000);

        // HTTP API end-to-end checks run in build.sh via curl against the real
        // server (this sandbox intercepts JVM-originated TCP, so an in-process
        // HttpClient cannot reach even localhost here; curl can and does).

        System.out.println("----");
        System.out.println("TOTAL: " + (passed + failed) + "  PASS: " + passed + "  FAIL: " + failed);
        if (failed > 0) System.exit(1);
    }
}
