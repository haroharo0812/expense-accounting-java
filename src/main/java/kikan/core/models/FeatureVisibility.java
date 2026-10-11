package kikan.core.models;

/** 機能一覧画面の1行 (既定と個別設定をあわせて表示する)。 */
public class FeatureVisibility {
    public Feature feature = new Feature();

    /** ロール既定での表示可否。 */
    public boolean defaultVisible;

    /** 個別設定。null なら既定に従う。 */
    public Boolean override;

    public boolean effective() {
        return override != null ? override : defaultVisible;
    }

    public String overrideName() {
        if (override == null) return "(既定)";
        return override ? "表示" : "非表示";
    }

    /** ロールが許可していない機能を表示する設定になっているか (操作は権限で拒否される)。 */
    public boolean isBeyondRole() {
        return Boolean.TRUE.equals(override) && !defaultVisible;
    }
}
