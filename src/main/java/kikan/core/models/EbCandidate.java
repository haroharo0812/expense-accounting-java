package kikan.core.models;

import java.math.BigDecimal;

/** 不明な行に対して出す、取引先の候補。 */
public final class EbCandidate {
    public String partnerCode = "";
    public String partnerName = "";

    /** 似ている度合い (0〜100)。 */
    public int score;

    /** なぜ候補に挙がったか (画面にそのまま出す)。 */
    public String reason = "";

    /** その取引先の未入金の請求書の残額合計。 */
    public BigDecimal openAmount = BigDecimal.ZERO;

    /** 金額がぴったり合う請求書があるか。 */
    public boolean amountMatches;

    /** 照合のもとになった名義 (登録済みのもの)。 */
    public String knownName;
}
