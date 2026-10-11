package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import kikan.core.Dec;
import kikan.core.Fmt;

/**
 * 掲示。全社・部門・ロール・個人を宛先にした社内のお知らせ。
 * 宛先は複数付けられ、そのいずれかに当てはまる利用者へ届く。
 */
public class Bulletin {
    public int bulletinId;
    public String title = "";
    public String body = "";
    public String category = Codes.BoardNotice;
    public String importance = Codes.ImpNormal;
    public LocalDate publishFrom = LocalDate.now();
    public LocalDate publishTo;
    public boolean isPinned;

    /** 既読の確認を求める掲示か (規程の周知など)。 */
    public boolean requiresAck;

    public String status = Codes.BoardDraft;
    public LocalDateTime publishedAt;
    public Integer publishedByUserId;
    public LocalDateTime createdAt;
    public int createdByUserId;
    public String createdByName;
    public LocalDateTime updatedAt;
    public int updatedByUserId;
    public byte[] rowVer;

    public List<BulletinTarget> targets = new ArrayList<>();

    /** この掲示を読んだか (一覧を引いた利用者から見て)。 */
    public boolean isRead;

    /** 宛先に含まれる利用者の数 (既読率の分母)。 */
    public int targetUserCount;

    /** 既読の人数。 */
    public int readCount;

    public String categoryName() {
        return Codes.boardCategoryName(category);
    }
    public String importanceName() {
        return Codes.importanceName(importance);
    }
    public String statusName() {
        return Codes.boardStatusName(status);
    }

    public boolean isPublished() {
        return Codes.BoardPublished.equals(status);
    }
    public boolean isEditable() {
        return Codes.BoardDraft.equals(status) || Codes.BoardPublished.equals(status);
    }

    /** 掲載期間の内側か。 */
    public boolean isInPeriod() {
        var today = LocalDate.now();
        return !publishFrom.isAfter(today) && (publishTo == null || !publishTo.isBefore(today));
    }

    /** いま一覧に出すべき掲示か。 */
    public boolean isVisibleNow() {
        return isPublished() && isInPeriod();
    }

    /** 宛先の説明 (「全社」「営業部, 工事部」など)。 */
    public String targetText() {
        return targets.isEmpty() ? "(宛先なし)" : String.join(", ", targets.stream().map(BulletinTarget::displayName).toList());
    }

    /** 既読率 (%)。 */
    public BigDecimal readRate() {
        return targetUserCount == 0 ? BigDecimal.ZERO
            : Dec.roundHalfUp(Dec.div(BigDecimal.valueOf(readCount).multiply(Dec.HUNDRED), targetUserCount), 1);
    }

    public String periodText() {
        return publishTo == null
            ? Fmt.d(publishFrom, "yyyy/MM/dd") + " 〜"
            : Fmt.d(publishFrom, "yyyy/MM/dd") + " 〜 " + Fmt.d(publishTo, "yyyy/MM/dd");
    }
}
