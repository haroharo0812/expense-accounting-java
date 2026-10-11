package kikan.core.models;

import java.time.LocalDate;

/** EDI 実行ログの検索条件。 */
public final class EdiLogFilter {
    public LocalDate from;
    public LocalDate to;
    public String interfaceCode;
    public String status;

    /** 失敗と一部エラーだけに絞る。 */
    public boolean failureOnly;
}
