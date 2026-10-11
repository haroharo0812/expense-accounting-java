package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 消し込む相手 (請求書・債務) の 1 件。
 * 画面で「どれにいくら充てるか」を選ぶのに使う。
 */
public final class NoteTarget {
    public String targetType = Codes.NoteTargetInvoice;
    public int targetId;
    public String targetNo = "";
    public String partnerCode = "";
    public String partnerName;
    public LocalDate dueDate;
    public BigDecimal amount = BigDecimal.ZERO;
    public BigDecimal settledAmount = BigDecimal.ZERO;
    public String title;

    /** まだ消し込まれていない額。 */
    public BigDecimal outstanding() { return amount.subtract(settledAmount); }
}
