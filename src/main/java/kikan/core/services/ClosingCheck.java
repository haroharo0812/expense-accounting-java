package kikan.core.services;

/**
 * 締め処理の事前チェック結果。
 * (C# の読み取り専用の自動プロパティ。フィールドでもメソッドでも読める)
 */
public final class ClosingCheck {

    public ClosingCheck(boolean isBlocking, String title, String detail) {
        this.isBlocking = isBlocking;
        this.title = title;
        this.detail = detail;
    }

    /** true=締められない / false=注意喚起のみ。 */
    public final boolean isBlocking;
    public final String title;
    public final String detail;

    public boolean isBlocking() {
        return isBlocking;
    }

    public String title() {
        return title;
    }

    public String detail() {
        return detail;
    }

    public String level() {
        return isBlocking ? "要対応" : "確認";
    }
}
