package kikan.core.models;

public class User {
    public int userId;
    public String loginId = "";
    public String userName = "";
    public String roleCode = Codes.RoleEmployee;
    public String deptCode = "";
    public String deptName;
    public String email;

    /** Microsoft Entra ID のオブジェクト ID (サインイン時の照合キー)。 */
    public String entraObjectId;

    public String bankCode;
    public String branchCode;
    public String bankAccountType;
    public String bankAccountNo;
    public String bankAccountKana;
    public boolean isActive = true;

    public String roleName() {
        return Codes.roleName(roleCode);
    }

    /** Entra ID のアカウントと紐づいているか。 */
    public boolean hasEntraLink() {
        return !(entraObjectId == null || entraObjectId.isBlank());
    }

    /** 経理系の権限 (仕訳・決算・支払) を持つか。 */
    public boolean isAccountingStaff() {
        return Codes.RoleAccounting.equals(roleCode) || Codes.RoleAdmin.equals(roleCode);
    }

    /** マスタ保守・監査ログ閲覧の権限を持つか。 */
    public boolean isAdmin() {
        return Codes.RoleAdmin.equals(roleCode);
    }

    @Override
    public String toString() {
        return userName + " (" + loginId + ")";
    }
}
