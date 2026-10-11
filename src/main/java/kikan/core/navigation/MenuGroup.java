package kikan.core.navigation;

import java.util.List;

/**
 * 左のナビゲーションと業務メニュー画面の 1 区分。
 * accentArgb はグループの色 (アイコンの円・見出しの帯に使う)。
 */
public record MenuGroup(
        String id,
        String title,
        String glyph,
        int accentArgb,
        String description,
        List<MenuLane> lanes) {

    public List<MenuItemDef> items() {
        return lanes.stream().flatMap(l -> l.items().stream()).toList();
    }

    /** C# の with { Lanes = ... }。 */
    public MenuGroup withLanes(List<MenuLane> newLanes) {
        return new MenuGroup(id, title, glyph, accentArgb, description, newLanes);
    }
}
