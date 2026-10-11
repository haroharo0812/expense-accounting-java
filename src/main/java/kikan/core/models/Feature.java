package kikan.core.models;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.regex.Pattern;

/** メニュー・画面の単位。利用者ごとに表示/非表示を切り替えられる。 */
public class Feature {
    public String featureKey = "";
    public String featureName = "";
    public String categoryName = "";
    public String description;

    /** 既定で表示するロール (カンマ区切り)。 */
    public String defaultRoles = "";

    /**
     * この機能が属する業態 (RETAIL / CONSTRUCTION / MANUFACTURING)。
     * null なら業態を問わず使う共通機能。
     */
    public String businessType;

    /**
     * 連結の頂点 (親会社) でだけ出す機能か。
     * 連結決算・統合 BI・連結税務がこれにあたる。
     */
    public boolean parentOnly;

    public int displayOrder;
    public boolean isActive = true;

    public List<String> roles() {
        return splitTrim(defaultRoles, ",");
    }

    /** C# の Split(sep, RemoveEmptyEntries | TrimEntries)。 */
    private static List<String> splitTrim(String s, String sep) {
        if (s == null) return List.of();
        return Arrays.stream(s.split(Pattern.quote(sep)))
            .map(String::strip)
            .filter(x -> !x.isEmpty())
            .toList();
    }

    /** このロールに対する既定の表示可否。 */
    public boolean isDefaultVisibleFor(String roleCode) {
        return roles().stream().anyMatch(r -> r.equalsIgnoreCase(roleCode));
    }

    /**
     * この機能が要求する業態。
     * {@code MANUFACTURING+RETAIL} のように「+」で連ねたものは、
     * そのすべてを使っている会社でだけ出す、という意味になる。
     */
    public List<String> requiredBusinessTypes() {
        return businessType == null || businessType.isBlank()
            ? List.of()
            : splitTrim(businessType, "+");
    }

    /** 業態の名前 (共通機能は「共通」)。 */
    public String businessTypeName() {
        var req = requiredBusinessTypes();
        return req.isEmpty()
            ? "共通"
            : String.join(" + ", req.stream().map(Codes::businessTypeName).toList());
    }

    /**
     * 有効な業態の一覧に照らして、この機能を使えるか。
     *
     * 製造小売 (SPA) の画面は、作る側と売る側の両方があって初めて意味を持つ。
     * 作るだけの会社に店舗の画面を出しても使いようがなく、
     * 仕入れて売るだけの会社に生産計画への展開を出しても押せない。
     * そのため「+」で連ねたものは、すべて満たすことを求める。
     */
    public boolean isEnabledFor(Collection<String> enabledBusinessTypes) {
        var req = requiredBusinessTypes();
        return req.isEmpty() ||
            req.stream().allMatch(t -> enabledBusinessTypes.stream().anyMatch(e -> t.equalsIgnoreCase(e)));
    }

    /** いま開いている会社で、この機能を出してよいか。 */
    public boolean isAllowedForCompany(boolean isParentCompany) {
        return !parentOnly || isParentCompany;
    }

    @Override
    public String toString() {
        return categoryName + " / " + featureName;
    }
}
