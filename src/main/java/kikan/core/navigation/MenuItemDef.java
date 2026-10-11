package kikan.core.navigation;

/** メニューの 1 項目。表示名は m_feature の機能名を使い、ここではアイコンだけを持つ。 */
public record MenuItemDef(String key, String glyph) { }
