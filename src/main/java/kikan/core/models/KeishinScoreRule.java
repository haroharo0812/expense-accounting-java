package kikan.core.models;

import java.math.BigDecimal;
import kikan.core.Dec;

/** 評点の換算規則。区分ごとの一次式。 */
public final class KeishinScoreRule {
    public int scoreRuleId;
    public String ruleType = "";
    public String ruleKey;
    public BigDecimal lowerBound = BigDecimal.ZERO;
    public BigDecimal upperBound;
    public BigDecimal slope = BigDecimal.ZERO;
    public BigDecimal intercept = BigDecimal.ZERO;
    public BigDecimal minScore;
    public BigDecimal maxScore;
    public String description;
    public boolean isActive = true;

    public boolean contains(BigDecimal value) {
        return value.compareTo(lowerBound) >= 0 && (upperBound == null || value.compareTo(upperBound) < 0);
    }

    /** この区分の式を当てはめる。 */
    public BigDecimal apply(BigDecimal value) {
        var score = slope.multiply(value).add(intercept);
        if (minScore != null && score.compareTo(minScore) < 0) score = minScore;
        if (maxScore != null && score.compareTo(maxScore) > 0) score = maxScore;
        return Dec.roundHalfUp(score, 0);
    }

    /** 告示の数値で置き換える前の仮置きか。 */
    public boolean isProvisional() { return description != null && description.contains("仮置き"); }
}
