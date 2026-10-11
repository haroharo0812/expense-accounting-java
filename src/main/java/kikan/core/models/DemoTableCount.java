package kikan.core.models;

import kikan.core.Fmt;

/** テーブル 1 つぶんの件数。消す前に「何が消えるか」を見せるために使う。 */
public final class DemoTableCount {
    public String tableName = "";
    public String featureName = "";
    public int rowCount;

    @Override
    public String toString() { return tableName + " " + Fmt.n0(rowCount); }
}
