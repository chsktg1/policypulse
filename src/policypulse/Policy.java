package policypulse;

import java.time.LocalDate;
import java.util.List;

/**
 * Supplemental insurance policy lifecycle.
 *
 * State machine (all dates are explicit inputs; no wall clock):
 *   ACTIVE --(installment unpaid, asOf passes its due date)--> GRACE_PERIOD
 *   GRACE_PERIOD --(payment received on/before grace end)--> ACTIVE
 *   GRACE_PERIOD --(asOf passes grace end)--> LAPSED
 *   LAPSED --(reinstate on/before reinstatement deadline, back premiums paid)--> ACTIVE
 *   LAPSED --(asOf passes reinstatement deadline)--> TERMINATED
 * Any other transition throws IllegalStateException.
 *
 * Grace period: 30 days starting the day after the missed due date.
 * Reinstatement window: 90 days starting the day after the lapse date.
 */
public final class Policy {
    public static final int GRACE_DAYS = 30;
    public static final int REINSTATEMENT_DAYS = 90;

    private final String id;
    private final String holderName;
    private final long annualPremiumCents;
    private final BillingMode mode;
    private final LocalDate startDate;
    private final List<PremiumSchedule.Installment> schedule;

    private PolicyStatus status = PolicyStatus.ACTIVE;
    private int paidInstallments = 0;          // installments paid, in order
    private LocalDate missedDueDate;           // due date of the missed installment (grace/lapse only)
    private LocalDate graceStartDate;
    private LocalDate graceEndDate;
    private LocalDate lapseDate;

    public Policy(String id, String holderName, long annualPremiumCents, BillingMode mode, LocalDate startDate) {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("policy id is required");
        if (holderName == null || holderName.isBlank()) throw new IllegalArgumentException("holder name is required");
        this.id = id;
        this.holderName = holderName;
        this.annualPremiumCents = annualPremiumCents;
        this.mode = mode;
        this.startDate = startDate;
        this.schedule = PremiumSchedule.generate(annualPremiumCents, mode, startDate);
    }

    public String id() { return id; }
    public String holderName() { return holderName; }
    public long annualPremiumCents() { return annualPremiumCents; }
    public BillingMode mode() { return mode; }
    public LocalDate startDate() { return startDate; }
    public List<PremiumSchedule.Installment> schedule() { return schedule; }
    public PolicyStatus status() { return status; }
    public int paidInstallments() { return paidInstallments; }
    public LocalDate graceStartDate() { return graceStartDate; }
    public LocalDate graceEndDate() { return graceEndDate; }
    public LocalDate lapseDate() { return lapseDate; }

    /** Next unpaid installment, or null if the year's schedule is fully paid. */
    public PremiumSchedule.Installment nextUnpaidInstallment() {
        return paidInstallments < schedule.size() ? schedule.get(paidInstallments) : null;
    }

    /**
     * Records that the next unpaid installment was not paid.
     * No transition while asOf is on/before the due date; the policy enters
     * grace on dueDate + 1. Returns true if it entered grace.
     */
    public boolean recordMissedPayment(LocalDate asOf) {
        requireStatus(PolicyStatus.ACTIVE, "record a missed payment");
        PremiumSchedule.Installment next = nextUnpaidInstallment();
        if (next == null) throw new IllegalStateException("no unpaid installment to miss on policy " + id);
        if (!asOf.isAfter(next.dueDate())) return false; // not yet missed
        this.missedDueDate = next.dueDate();
        this.graceStartDate = next.dueDate().plusDays(1);
        this.graceEndDate = graceStartDate.plusDays(GRACE_DAYS - 1);
        this.status = PolicyStatus.GRACE_PERIOD;
        return true;
    }

    /**
     * Records a payment for the next unpaid installment.
     * In grace, a payment on/before the grace end returns the policy to ACTIVE.
     * Rejected (IllegalStateException) for LAPSED / TERMINATED policies.
     */
    public void recordPayment(long amountCents, LocalDate paymentDate) {
        if (status == PolicyStatus.LAPSED || status == PolicyStatus.TERMINATED) {
            throw new IllegalStateException("cannot accept a normal payment while " + status + " on policy " + id);
        }
        PremiumSchedule.Installment next = nextUnpaidInstallment();
        if (next == null) throw new IllegalStateException("schedule already fully paid on policy " + id);
        if (amountCents != next.amountCents()) {
            throw new IllegalArgumentException("payment " + amountCents + " does not match installment amount " + next.amountCents());
        }
        if (status == PolicyStatus.GRACE_PERIOD && paymentDate.isAfter(graceEndDate)) {
            throw new IllegalStateException("payment on " + paymentDate + " is after grace end " + graceEndDate + " on policy " + id);
        }
        paidInstallments++;
        if (status == PolicyStatus.GRACE_PERIOD) {
            status = PolicyStatus.ACTIVE;
            missedDueDate = null;
            graceStartDate = null;
            graceEndDate = null;
        }
    }

    /** Advances time: GRACE_PERIOD -> LAPSED after grace end; LAPSED -> TERMINATED after the reinstatement window. */
    public void evaluate(LocalDate asOf) {
        if (status == PolicyStatus.GRACE_PERIOD && asOf.isAfter(graceEndDate)) {
            status = PolicyStatus.LAPSED;
            lapseDate = graceEndDate.plusDays(1);
        } else if (status == PolicyStatus.LAPSED && asOf.isAfter(reinstatementDeadline())) {
            status = PolicyStatus.TERMINATED;
        }
    }

    public LocalDate reinstatementDeadline() {
        return lapseDate == null ? null : lapseDate.plusDays(REINSTATEMENT_DAYS - 1);
    }

    /**
     * Back premiums due to reinstate: every installment due on/after the missed
     * due date and on/before the reinstatement date (those are the unpaid
     * installments that came due while the policy was in grace / lapsed).
     */
    public long backPremiumsDueCents(LocalDate reinstatementDate) {
        requireStatus(PolicyStatus.LAPSED, "compute back premiums");
        long due = 0;
        for (int i = paidInstallments; i < schedule.size(); i++) {
            PremiumSchedule.Installment inst = schedule.get(i);
            if (!inst.dueDate().isBefore(missedDueDate) && !inst.dueDate().isAfter(reinstatementDate)) {
                due += inst.amountCents();
            }
        }
        return due;
    }

    /**
     * Reinstates a LAPSED policy within the reinstatement window.
     * Returns the back premiums due (cents) that must be collected.
     * Throws IllegalStateException from any other status, or after the deadline.
     */
    public long reinstate(LocalDate reinstatementDate) {
        requireStatus(PolicyStatus.LAPSED, "reinstate");
        if (reinstatementDate.isAfter(reinstatementDeadline())) {
            throw new IllegalStateException("reinstatement window closed on " + reinstatementDeadline() + " for policy " + id);
        }
        long due = backPremiumsDueCents(reinstatementDate);
        // Collect the back premiums: mark every installment due on/before the reinstatement date as paid.
        while (paidInstallments < schedule.size()
                && !schedule.get(paidInstallments).dueDate().isAfter(reinstatementDate)) {
            paidInstallments++;
        }
        status = PolicyStatus.ACTIVE;
        missedDueDate = null;
        graceStartDate = null;
        graceEndDate = null;
        lapseDate = null;
        return due;
    }

    private void requireStatus(PolicyStatus expected, String action) {
        if (status != expected) {
            throw new IllegalStateException("cannot " + action + " while " + status + " on policy " + id + " (requires " + expected + ")");
        }
    }
}
