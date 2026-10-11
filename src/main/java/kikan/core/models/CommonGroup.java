package kikan.core.models;

/**
 * 機能に結びつけられないテーブルのための、共通の区分。
 * どの画面にも出てこないので <c>m_feature</c> には入れていない。
 */
public final class CommonGroup {
    public CommonGroup(String key, String name, String category) {
        this.key = key;
        this.name = name;
        this.category = category;
    }

    public final String key;
    public final String name;
    public final String category;
}
