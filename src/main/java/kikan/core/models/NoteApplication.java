package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 証書と、請求書 / 債務 の消し込み。
 * 1 枚でまとめて複数の請求書を回収することがあるため、別に持つ。
 */
public final class NoteApplication {
    public int noteAppId;
    public int noteId;
    public String targetType = Codes.NoteTargetInvoice;
    public int targetId;
    public BigDecimal appliedAmount = BigDecimal.ZERO;

    /*--- 表示用 ---*/
    public String targetNo;
    public LocalDate targetDueDate;
    public String targetTitle;

    public boolean isInvoice() { return Codes.NoteTargetInvoice.equals(targetType); }
}
