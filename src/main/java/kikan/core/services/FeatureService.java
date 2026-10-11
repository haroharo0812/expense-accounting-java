package kikan.core.services;

import kikan.core.data.Database;
import kikan.core.data.Row;
import kikan.core.models.Codes;
import kikan.core.models.Feature;
import kikan.core.models.FeatureVisibility;
import kikan.core.models.User;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static kikan.core.data.Database.p;

/**
 * 機能 (メニュー) の表示制御。
 *
 * 既定はロールで決まり、利用者ごとの設定があればそれが優先される。
 * 表示制御はあくまで導線の制御であり、実際の操作可否は各サービスの権限判定で担保する。
 */
public final class FeatureService {
    private final Database db;
    private final AuditService audit;

    /** 個別設定 1 件 (C# のタプル (string FeatureKey, bool? Visible))。visible が null なら既定に戻す。 */
    public record FeatureOverride(String featureKey, Boolean visible) { }

    public FeatureService(Database db, AuditService audit) {
        this.db = db;
        this.audit = audit;
    }

    /**
     * 有効な業態 (システム設定 BUSINESS_TYPES)。
     * 1 つの会社が物販・工事・製造を兼ねることを前提に、複数を有効にできる。
     * 設定が空のときは、業態で絞らない (すべて表示する)。
     */
    public List<String> getEnabledBusinessTypes() {
        var value = db.queryFirst(
                "SELECT ConfigValue FROM dbo.m_system_config WHERE ConfigKey = @Key;",
                r -> r.getString(0), p("@Key", Codes.CfgBusinessTypes));

        if (value == null || value.isBlank()) {
            return new ArrayList<>(List.of(Codes.BizRetail, Codes.BizConstruction, Codes.BizManufacturing));
        }

        return new ArrayList<>(Arrays.stream(value.split(","))
                .map(String::strip)
                .filter(v -> !v.isEmpty())
                .map(v -> v.toUpperCase(Locale.ROOT))
                .distinct()
                .toList());
    }

    /** 有効な業態を設定する。 */
    public void setEnabledBusinessTypes(User actor, Iterable<String> businessTypes) {
        if (!actor.isAdmin())
            throw new BusinessException("業態を変更できるのはシステム管理者だけです。");

        var set = new LinkedHashSet<String>();
        for (var v : businessTypes) set.add(v.strip().toUpperCase(Locale.ROOT));
        var value = String.join(",", set);

        db.execute("""

                UPDATE dbo.m_system_config SET ConfigValue = @Value, UpdatedAt = SYSDATETIME() WHERE ConfigKey = @Key;""",
                p("@Key", Codes.CfgBusinessTypes), p("@Value", value));

        audit.log(actor, "BUSINESS_TYPES_CHANGED", "CONFIG", Codes.CfgBusinessTypes, value);
    }

    private static Feature mapFeature(Row r) throws SQLException {
        var f = new Feature();
        f.featureKey = r.getString("FeatureKey");
        f.featureName = r.getString("FeatureName");
        f.categoryName = r.getString("CategoryName");
        f.description = r.getStringOrNull("Description");
        f.defaultRoles = r.getString("DefaultRoles");
        f.businessType = r.getStringOrNull("BusinessType");
        f.parentOnly = r.getBool("ParentOnly");
        f.displayOrder = r.getInt("DisplayOrder");
        f.isActive = r.getBool("IsActive");
        return f;
    }

    public List<Feature> listFeatures() {
        return listFeatures(true);
    }

    public List<Feature> listFeatures(boolean activeOnly) {
        return db.query("""

                SELECT FeatureKey, FeatureName, CategoryName, Description, DefaultRoles, BusinessType,
                       ParentOnly, DisplayOrder, IsActive
                FROM dbo.m_feature
                WHERE (@ActiveOnly = 0 OR IsActive = 1)
                ORDER BY DisplayOrder, FeatureKey;""", FeatureService::mapFeature, p("@ActiveOnly", activeOnly));
    }

    public Set<String> getVisibleKeys(User user) {
        return getVisibleKeys(user, true);
    }

    /**
     * この利用者に出す機能キー (大文字小文字を区別しない集合)。
     *
     * isParentCompany には、いま開いている会社が連結の頂点かどうかを渡す。
     * 連結決算などの機能は、子会社でログインしたときには出さない。
     */
    public Set<String> getVisibleKeys(User user, boolean isParentCompany) {
        var features = listFeatures();
        var overrides = getOverrides(user.userId);
        var enabled = getEnabledBusinessTypes();

        var set = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        for (var f : features) {
            // 使っていない業態の機能は、利用者ごとの設定より先に落とす
            if (!f.isEnabledFor(enabled)) continue;

            // 親会社だけの機能は、子会社では利用者の設定にかかわらず出さない
            if (!f.isAllowedForCompany(isParentCompany)) continue;

            var ov = overrides.get(f.featureKey);
            var visible = ov != null ? ov : f.isDefaultVisibleFor(user.roleCode);
            if (visible) set.add(f.featureKey);
        }
        return set;
    }

    /** 利用者ごとの個別設定 (キーは大文字小文字を区別しない)。 */
    public Map<String, Boolean> getOverrides(int userId) {
        var dict = new TreeMap<String, Boolean>(String.CASE_INSENSITIVE_ORDER);
        for (var e : db.query(
                "SELECT FeatureKey, IsVisible FROM dbo.m_user_feature WHERE UserId = @Id;",
                r -> Map.entry(r.getString(0), r.getBool(1)), p("@Id", userId))) {
            dict.put(e.getKey(), e.getValue());
        }
        return dict;
    }

    /** 利用者ごとの設定画面用に、既定と個別設定を並べた一覧を返す。 */
    public List<FeatureVisibility> getVisibilityList(User target) {
        var overrides = getOverrides(target.userId);

        var list = new ArrayList<FeatureVisibility>();
        for (var f : listFeatures(false)) {
            var v = new FeatureVisibility();
            v.feature = f;
            v.defaultVisible = f.isDefaultVisibleFor(target.roleCode);
            v.override = overrides.get(f.featureKey);
            list.add(v);
        }
        return list;
    }

    /** 個別設定をまとめて保存する。null の項目は既定に戻す。 */
    public void saveOverrides(User actor, int targetUserId, Iterable<FeatureOverride> settings) {
        if (!actor.isAdmin())
            throw new BusinessException("機能の表示設定を変更する権限がありません。");

        var list = new ArrayList<FeatureOverride>();
        settings.forEach(list::add);

        db.inTransaction(tx -> {
            for (var s : list) {
                var key = s.featureKey();
                var visible = s.visible();
                if (visible == null) {
                    Database.execute(tx,
                            "DELETE FROM dbo.m_user_feature WHERE UserId = @U AND FeatureKey = @K;",
                            p("@U", targetUserId), p("@K", key));
                } else {
                    Database.execute(tx, """

                            UPDATE dbo.m_user_feature
                            SET IsVisible = @V, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @By
                            WHERE UserId = @U AND FeatureKey = @K;
                            IF @@ROWCOUNT = 0
                                INSERT INTO dbo.m_user_feature (UserId, FeatureKey, IsVisible, UpdatedByUserId)
                                VALUES (@U, @K, @V, @By);""",
                            p("@U", targetUserId), p("@K", key), p("@V", visible), p("@By", actor.userId));
                }
            }

            var changed = list.stream().filter(x -> x.visible() != null).count();
            AuditService.log(tx, actor, "FEATURE_VISIBILITY_SAVED", "USER", Integer.toString(targetUserId),
                    "個別設定 " + changed + " 件 / 既定に戻し " + (list.size() - changed) + " 件");
        });
    }

    /** 指定利用者の個別設定をすべて削除し、ロール既定に戻す。 */
    public void resetToDefault(User actor, int targetUserId) {
        if (!actor.isAdmin())
            throw new BusinessException("機能の表示設定を変更する権限がありません。");

        db.execute("DELETE FROM dbo.m_user_feature WHERE UserId = @U;", p("@U", targetUserId));
        audit.log(actor, "FEATURE_VISIBILITY_RESET", "USER", Integer.toString(targetUserId));
    }
}
