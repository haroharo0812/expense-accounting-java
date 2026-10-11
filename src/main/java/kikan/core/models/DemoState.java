package kikan.core.models;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import kikan.core.Fmt;

/*==================================================================
 * デモデータの切替
 *
 *   デモを入れ替えるのと、デモを消して本番として使い始めるのを
 *   画面からできるようにするための入れ物。
 *================================================================*/

/** いま入っているデモデータの状態。 */
public final class DemoState {
    public String mode = Codes.DemoStandard;
    public String constTypeCode;
    public String constTypeName;

    /** 伝票データの行数の合計。0 なら「データ無し」の状態。 */
    public int transactionRows;
    public List<DemoTableCount> counts = new ArrayList<>();

    public LocalDateTime lastAppliedAt;
    public String lastAppliedBy;

    public String modeName() { return Codes.demoModeName(mode); }

    /** 本番として使い始められる状態か (伝票データが 1 行も無い)。 */
    public boolean isEmpty() { return transactionRows == 0; }

    public String label() {
        return Codes.DemoConstruction.equals(mode) && constTypeName != null && !constTypeName.isEmpty()
            ? modeName() + " : " + constTypeName
            : modeName();
    }

    @Override
    public String toString() { return label() + " (" + Fmt.n0(transactionRows) + " 行)"; }
}
