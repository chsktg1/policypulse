package policypulse;

public enum BillingMode {
    MONTHLY(12, 1),
    QUARTERLY(4, 3),
    ANNUAL(1, 12);

    private final int installmentsPerYear;
    private final int monthsPerInstallment;

    BillingMode(int installmentsPerYear, int monthsPerInstallment) {
        this.installmentsPerYear = installmentsPerYear;
        this.monthsPerInstallment = monthsPerInstallment;
    }

    public int installmentsPerYear() { return installmentsPerYear; }
    public int monthsPerInstallment() { return monthsPerInstallment; }
}
