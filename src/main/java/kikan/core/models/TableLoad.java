package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/*--------------------------------------------------------------------
 * 負荷の状況
 *------------------------------------------------------------------*/

/** テーブル 1 つの、いまの状態。 */
public final class TableLoad {
    public String tableName = "";

    /*--- 機能 (画面に出すのはこちら) ---*/
    public String featureKey = "";
    public String featureName = "";
    public String categoryName = "";
    public String role = "";

    /*--- 大きさ ---*/
    public long rowCount;
    public long dataKb;
    public long indexKb;
    public long totalKb;

    /*--- 読み書き。データベースが開いてからの回数 ---*/
    public long reads;
    public long writes;
    public LocalDateTime lastAccessAt;

    /*--- 索引 ---*/
    public int indexCount;
    public BigDecimal maxFragmentPercent;

    /*--- 前の記録との差 (記録がある場合だけ) ---*/
    public Long rowDelta;
    public Long kbDelta;

    /** 1 行あたりの平均バイト数。行が無ければ 0。 */
    public long bytesPerRow() { return rowCount > 0 ? totalKb * 1024 / rowCount : 0; }

    /** 読み書きの合計。並べ替えの軸に使う。 */
    public long access() { return reads + writes; }
}
