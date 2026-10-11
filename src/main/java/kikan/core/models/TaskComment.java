package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Objects;
import kikan.core.Fmt;

/** 作業依頼の対応履歴。コメントと、状態・進捗・担当者の変更を 1 本の時系列で残す。 */
public class TaskComment {
    public int taskCommentId;
    public int taskId;
    public String comment;
    public String statusBefore;
    public String statusAfter;
    public Integer progressBefore;
    public Integer progressAfter;
    public Integer assigneeBefore;
    public String assigneeBeforeName;
    public Integer assigneeAfter;
    public String assigneeAfterName;
    public BigDecimal spentHours = BigDecimal.ZERO;
    public LocalDateTime createdAt;
    public int createdByUserId;
    public String createdByName;

    /** この履歴が表す変更の説明。コメントだけなら空。 */
    public String changeText() {
        var parts = new ArrayList<String>();

        if (statusBefore != null && statusAfter != null && !statusBefore.equals(statusAfter)) {
            parts.add("状態 " + Codes.workTaskStatusName(statusBefore) + " → " + Codes.workTaskStatusName(statusAfter));
        }

        if (progressBefore != null && progressAfter != null && !progressBefore.equals(progressAfter))
            parts.add("進捗 " + progressBefore + "% → " + progressAfter + "%");

        if (!Objects.equals(assigneeBefore, assigneeAfter)) {
            parts.add("担当 " + (assigneeBeforeName != null ? assigneeBeforeName : "(未割当)")
                + " → " + (assigneeAfterName != null ? assigneeAfterName : "(未割当)"));
        }

        if (spentHours.signum() > 0) parts.add("作業時間 +" + Fmt.n(spentHours, "0.##") + "h");

        return String.join(" / ", parts);
    }

    public boolean hasChange() {
        return changeText().length() > 0;
    }
}
