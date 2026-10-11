package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

public class Payable {
    public int payableId;
    public String payableNo = "";
    public String payeeType = Codes.PayeeEmployee;
    public Integer payeeUserId;
    public String payeePartnerCode;
    public String payeeName;
    public String sourceType = "";
    public Integer sourceId;
    public String sourceNo;
    public String accountCode = "";
    public String accountName;
    public LocalDate dueDate;
    public BigDecimal amount = BigDecimal.ZERO;
    public BigDecimal paidAmount = BigDecimal.ZERO;
    public String status = Codes.PayableOpen;
    public String description;
    public LocalDateTime createdAt;

    /*--- 振込先 (支払データ作成用) ---*/
    public String bankCode;
    public String branchCode;
    public String bankAccountType;
    public String bankAccountNo;
    public String bankAccountKana;

    public BigDecimal remainingAmount() {
        return amount.subtract(paidAmount);
    }
    public String statusName() {
        return Codes.payableStatusName(status);
    }
    public boolean isOverdue() {
        return (Codes.PayableOpen.equals(status) || Codes.PayablePartial.equals(status))
            && dueDate != null && dueDate.isBefore(LocalDate.now());
    }

    /** 振込に必要な口座情報が揃っているか。 */
    public boolean hasBankAccount() {
        return !isBlank(bankCode) &&
            !isBlank(branchCode) &&
            !isBlank(bankAccountType) &&
            !isBlank(bankAccountNo) &&
            !isBlank(bankAccountKana);
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
