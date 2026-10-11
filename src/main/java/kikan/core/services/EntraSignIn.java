package kikan.core.services;

/** Entra ID からのサインイン結果 (アプリ内の利用者への突き合わせ前)。 */
public final class EntraSignIn {
    /** Entra ID のオブジェクト ID (不変。利用者の識別に使う)。 */
    public String objectId = "";

    /** ユーザー プリンシパル名 (通常はメールアドレス形式)。 */
    public String userPrincipalName = "";

    public String displayName;
    public String tenantId;
}
