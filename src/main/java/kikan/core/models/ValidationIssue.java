package kikan.core.models;

/** 入力チェック結果の1件。 */
public class ValidationIssue {
    public ValidationIssue(boolean isError, String target, String message) {
        this.isError = isError;
        this.target = target;
        this.message = message;
    }

    /** true=エラー (申請不可) / false=警告 (理由付きで申請可)。 */
    public final boolean isError;
    public final String target;
    public final String message;

    public String level() {
        return isError ? "エラー" : "警告";
    }

    @Override
    public String toString() {
        return "[" + level() + "] " + target + " : " + message;
    }
}
