package kikan.core.models;

import java.time.LocalDate;
import java.time.LocalDateTime;

public class Partner {
    public String partnerCode = "";
    public String partnerName = "";
    public String partnerKana;
    public String invoiceRegNo;
    public String bankCode;
    public String branchCode;
    public String bankAccountType;
    public String bankAccountNo;
    public String bankAccountKana;
    public Integer closingDay;
    public Integer paymentMonthOffset;
    public Integer paymentDay;
    public boolean isActive = true;

    /**
     * この取引先がグループ会社そのものである場合の会社コード。
     * 連結決算で内部取引を抜き出すときに使う。自社は入れない。
     */
    public String groupCompanyCode;

    /** グループ会社との取引か。 */
    public boolean isGroupCompany() {
        return !(groupCompanyCode == null || groupCompanyCode.isBlank());
    }

    public boolean hasInvoiceReg() {
        return !(invoiceRegNo == null || invoiceRegNo.isBlank());
    }

    public boolean hasPaymentTerms() {
        return closingDay != null && paymentMonthOffset != null && paymentDay != null;
    }

    public String paymentTermsText() {
        return hasPaymentTerms()
            ? dayText(closingDay) + "締 " + paymentMonthOffset + "ヶ月後" + dayText(paymentDay) + "払"
            : "";
    }

    /**
     * 支払条件から支払期日を求める。
     * 締日を過ぎた取引は翌月締めとし、締め月の {@code PaymentMonthOffset} ヶ月後の支払日を返す。
     * 支払条件が未設定の取引先は翌月末とする。
     */
    public LocalDate calculateDueDate(LocalDate transactionDate) {
        var d = transactionDate;

        if (!hasPaymentTerms())
            return endOfMonth(LocalDate.of(d.getYear(), d.getMonthValue(), 1).plusMonths(1));

        int closing = closingDay;
        var closingMonth = LocalDate.of(d.getYear(), d.getMonthValue(), 1);
        if (d.getDayOfMonth() > Math.min(closing, d.lengthOfMonth()))
            closingMonth = closingMonth.plusMonths(1);

        var payMonth = closingMonth.plusMonths(paymentMonthOffset);
        int day = Math.min(paymentDay, payMonth.lengthOfMonth());
        return LocalDate.of(payMonth.getYear(), payMonth.getMonthValue(), day);
    }

    /** 日時で渡された場合 (C# の transactionDate.Date)。 */
    public LocalDate calculateDueDate(LocalDateTime transactionDate) {
        return calculateDueDate(transactionDate.toLocalDate());
    }

    private static LocalDate endOfMonth(LocalDate monthStart) {
        return LocalDate.of(monthStart.getYear(), monthStart.getMonthValue(), monthStart.lengthOfMonth());
    }

    private static String dayText(int day) {
        return day >= 31 ? "末日" : day + "日";
    }

    @Override
    public String toString() {
        return partnerCode + " " + partnerName;
    }
}
