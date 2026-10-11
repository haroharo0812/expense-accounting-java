package kikan.app.controls;

import kikan.core.models.Account;
import kikan.core.models.Department;
import kikan.core.models.ExpenseCategory;
import kikan.core.models.Partner;
import kikan.core.models.TaxClass;

/** コード付きマスタの1件を表す、候補表示用の項目。 */
public final class CodeItem {
    public CodeItem(String code, String name, String kana) {
        this.code = code;
        this.name = name;
        this.kana = kana;
    }

    public CodeItem(String code, String name) {
        this(code, name, null);
    }

    private final String code;
    private final String name;
    private final String kana;

    public String code() {
        return code;
    }

    public String name() {
        return name;
    }

    public String kana() {
        return kana;
    }

    public String display() {
        return code + "  " + name;
    }

    @Override
    public String toString() {
        return display();
    }

    public static CodeItem from(Account a) {
        return new CodeItem(a.accountCode, a.accountName, a.accountKana);
    }

    public static CodeItem from(Department d) {
        return new CodeItem(d.deptCode, d.deptName);
    }

    public static CodeItem from(Partner p) {
        return new CodeItem(p.partnerCode, p.partnerName, p.partnerKana);
    }

    public static CodeItem from(TaxClass t) {
        return new CodeItem(t.taxCode, t.taxName);
    }

    public static CodeItem from(ExpenseCategory c) {
        return new CodeItem(c.categoryCode, c.categoryName);
    }
}
