package kikan.core.models;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/** BI 画面 1 枚ぶんの設定。 */
public final class BiLayout {
    public int layoutId;
    public String layoutName = "";

    /** null = 全社の既定。値が入っていればその利用者だけの設定。 */
    public Integer ownerUserId;

    public String description;
    public int columnCount = 2;
    public int cardHeight = 260;
    public boolean showKpi = true;
    public boolean isDefault;
    public LocalDateTime updatedAt;

    public List<BiLayoutCard> cards = new ArrayList<>();

    public boolean isCommon() { return ownerUserId == null; }

    /** 実際に描くカード。表示するものだけを、並び順で返す。 */
    public List<BiLayoutCard> visibleCards() {
        return cards.stream().filter(c -> c.isVisible)
            .sorted(Comparator.comparingInt((BiLayoutCard c) -> c.displayOrder).thenComparingInt(c -> c.cardNo))
            .collect(Collectors.toCollection(ArrayList::new));
    }

    @Override
    public BiLayout clone() {
        var c = new BiLayout();
        c.layoutId = layoutId;
        c.layoutName = layoutName;
        c.ownerUserId = ownerUserId;
        c.description = description;
        c.columnCount = columnCount;
        c.cardHeight = cardHeight;
        c.showKpi = showKpi;
        c.isDefault = isDefault;
        c.updatedAt = updatedAt;
        c.cards = cards.stream().map(BiLayoutCard::clone).collect(Collectors.toCollection(ArrayList::new));
        return c;
    }
}
