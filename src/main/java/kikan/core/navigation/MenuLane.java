package kikan.core.navigation;

import java.util.List;

/** グループの中の 1 本の流れ (例 : 業種別業務 の「工事」)。 */
public record MenuLane(String title, LaneFlow flow, List<MenuItemDef> items) {

    /** C# の with { Items = ... }。 */
    public MenuLane withItems(List<MenuItemDef> newItems) {
        return new MenuLane(title, flow, newItems);
    }
}
