package kikan.core.models;

public enum StatementRowKind {
    /** 区分見出し。 */
    Section,
    /** 勘定科目の明細行。 */
    Detail,
    /** 区分小計。 */
    Subtotal,
    /** 利益段階などの合計。 */
    Total,
    /** 空行。 */
    Blank;
}
