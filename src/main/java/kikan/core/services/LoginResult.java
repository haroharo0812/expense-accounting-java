package kikan.core.services;

import kikan.core.models.User;

/** ログインの結果。 */
public final class LoginResult {
    public boolean success;
    public User user;
    public String errorMessage;

    /**
     * Entra ID のサインインには成功したが、対応する利用者が登録されていない状態。
     * 画面はこの場合だけ「既存の利用者に紐づける」案内を出す。
     */
    public boolean needsLink;

    public static LoginResult ok(User u) {
        var r = new LoginResult();
        r.success = true;
        r.user = u;
        return r;
    }

    public static LoginResult fail(String message) {
        var r = new LoginResult();
        r.success = false;
        r.errorMessage = message;
        return r;
    }

    public static LoginResult linkRequired(String message) {
        var r = new LoginResult();
        r.success = false;
        r.errorMessage = message;
        r.needsLink = true;
        return r;
    }
}
