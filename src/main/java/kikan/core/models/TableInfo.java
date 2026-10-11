package kikan.core.models;

/*--------------------------------------------------------------------
 * テーブルと機能の対応
 *
 * 画面には<b>機能名</b>で出す。テーブル名だけを並べても、
 * どの業務が重いのかが読み取れないため。
 *
 * ここに持つ理由は BiMetricCatalog / ReportCatalog と同じで、
 * 対応はスキーマと一対一に結びついており、
 * データベースに置くとスキーマを変えたときに直し忘れるから。
 * テストが「データベースの全テーブルがこの表に載っていること」を見張る。
 *------------------------------------------------------------------*/

/** テーブル 1 つと、それを使う機能の対応。 */
public final class TableInfo {
    public TableInfo(String table, String featureKey, String role) {
        this.table = table;
        this.featureKey = featureKey;
        this.role = role;
    }

    /** テーブル名 (<c>t_journal</c> など)。 */
    public final String table;

    /**
     * 使う機能。<c>m_feature.FeatureKey</c> か、
     * どの機能のものとも言い切れないものに付ける共通キー (<c>common.*</c>)。
     */
    public final String featureKey;

    /** その機能の中で、このテーブルが持っているもの。 */
    public final String role;
}
