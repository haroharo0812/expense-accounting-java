package kikan.core.models;

/** 掲示板の検索条件。 */
public class BulletinFilter {
    public String category;
    public String importance;
    public String status;
    public String keyword;

    /** 自分宛てのものだけに絞る。 */
    public boolean mineOnly = true;

    /** 未読だけに絞る。 */
    public boolean unreadOnly;

    /** 掲載期間を過ぎたものも含める。 */
    public boolean includeExpired;
}
