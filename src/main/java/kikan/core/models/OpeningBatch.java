package kikan.core.models;

import java.time.LocalDate;
import java.time.LocalDateTime;

/*==================================================================
 * 導入開始前の残高
 *
 *   使い始める日の朝の残高を入れる。
 *   科目 × 部門の残高だけでは足りないので、その下に補助明細を置く。
 *   補助明細の合計と科目残高が合っているかを、確定する前に検算する。
 *================================================================*/

/** 導入残高の登録 1 回ぶん。 */
public final class OpeningBatch {
    public int openingId;
    public String openingNo = "";
    public String title = "";
    public int fiscalYear = LocalDate.now().getYear();
    public LocalDate openingDate = LocalDate.now();
    public String status = Codes.OpeningDraft;
    public LocalDateTime fixedAt;
    public String fixedByName;
    public String remarks;
    public LocalDateTime createdAt;
    public String createdByName;

    public String statusName() { return Codes.openingStatusName(status); }
    public boolean isEditable() { return Codes.OpeningDraft.equals(status); }

    @Override
    public String toString() { return openingNo + " " + title + " (" + statusName() + ")"; }
}
