package kikan.core.services;

import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbTx;

import java.time.temporal.TemporalAccessor;

import static kikan.core.data.Database.p;

/**
 * 伝票番号の採番。MERGE + HOLDLOCK により同時実行でも重複しない。
 * 必ず業務処理と同じトランザクション内で呼び出す。
 * (日付は LocalDate / LocalDateTime のどちらでも渡せる)
 */
public final class NumberGenerator {
    private NumberGenerator() { }

    private static final String MergeSql = """

            MERGE dbo.t_number_sequence WITH (HOLDLOCK) AS t
            USING (SELECT @Key AS SequenceKey) AS s
                ON t.SequenceKey = s.SequenceKey
            WHEN MATCHED THEN
                UPDATE SET LastNumber = t.LastNumber + 1
            WHEN NOT MATCHED THEN
                INSERT (SequenceKey, LastNumber) VALUES (@Key, 1)
            OUTPUT INSERTED.LastNumber;""";

    private static int next(DbTx tx, String key) {
        var v = Database.scalar(tx, MergeSql, p("@Key", key));
        return Conv.toInt(v);
    }

    private static String ym(TemporalAccessor date) {
        return Fmt.d(date, "yyyyMM");
    }

    /**
     * 接頭辞と桁数を指定して採る。
     * 決まった名前を用意するほどでもないものに使う。
     *   nextByPrefix(tx, "NTR", date, 4) → NTR-202609-0001
     */
    public static String nextByPrefix(DbTx tx, String prefix, TemporalAccessor date, int digits) {
        return format(prefix, date, digits, next(tx, prefix + "-" + ym(date)));
    }

    public static String nextByPrefix(DbTx tx, String prefix, TemporalAccessor date) {
        return nextByPrefix(tx, prefix, date, 4);
    }

    /** 経費申請番号 : EXP-202609-0001 */
    public static String nextExpenseNo(DbTx tx, TemporalAccessor date) { return std(tx, "EXP", date, 4); }

    /** 仕訳番号 : JNL-202609-00001 */
    public static String nextJournalNo(DbTx tx, TemporalAccessor date) { return std(tx, "JNL", date, 5); }

    /** 債務番号 : PAY-202609-0001 */
    public static String nextPayableNo(DbTx tx, TemporalAccessor date) { return std(tx, "PAY", date, 4); }

    /** 汎用申請番号 : RNG-202609-0001 (接頭辞は申請種別マスタから) */
    public static String nextGeneralNo(DbTx tx, String prefix, TemporalAccessor date) { return std(tx, prefix, date, 4); }

    /** 見積番号 : QUO-202609-0001 */
    public static String nextQuotationNo(DbTx tx, TemporalAccessor date) { return std(tx, "QUO", date, 4); }

    /** 販売見積番号 : SQ-202609-0001 */
    public static String nextSalesQuoteNo(DbTx tx, TemporalAccessor date) { return std(tx, "SQ", date, 4); }

    /** 発注番号 : PO-202609-0001 */
    public static String nextOrderNo(DbTx tx, TemporalAccessor date) { return std(tx, "PO", date, 4); }

    /** 作業依頼番号 : TSK-202609-0001 */
    public static String nextTaskNo(DbTx tx, TemporalAccessor date) { return std(tx, "TSK", date, 4); }

    /** 製造ロット番号 : LOT-202609-0001 */
    public static String nextLotNo(DbTx tx, TemporalAccessor date) { return std(tx, "LOT", date, 4); }

    /** 請求番号 : INV-202609-0001 */
    public static String nextInvoiceNo(DbTx tx, TemporalAccessor date) { return std(tx, "INV", date, 4); }

    /** 入金番号 : RCP-202609-0001 */
    public static String nextReceiptNo(DbTx tx, TemporalAccessor date) { return std(tx, "RCP", date, 4); }

    /** 支払番号 : PMT-202609-0001 */
    public static String nextPaymentNo(DbTx tx, TemporalAccessor date) { return std(tx, "PMT", date, 4); }

    /** 連結番号 : CNS-202609-0001 */
    public static String nextConsolidationNo(DbTx tx, TemporalAccessor date) { return std(tx, "CNS", date, 4); }

    /** 経営事項審査 : KSN-202609-0001 */
    public static String nextKeishinNo(DbTx tx, TemporalAccessor date) { return std(tx, "KSN", date, 4); }

    /** 積算番号 : EST-202609-0001 */
    public static String nextEstimateNo(DbTx tx, TemporalAccessor date) { return std(tx, "EST", date, 4); }

    /** 生産計画番号 : MPS-202609-0001 */
    public static String nextProductionPlanNo(DbTx tx, TemporalAccessor date) { return std(tx, "MPS", date, 4); }

    /** 所要量計算番号 : MRP-202609-0001 */
    public static String nextMrpRunNo(DbTx tx, TemporalAccessor date) { return std(tx, "MRP", date, 4); }

    /** 外注加工番号 : SBC-202609-0001 */
    public static String nextSubcontractNo(DbTx tx, TemporalAccessor date) { return std(tx, "SBC", date, 4); }

    private static String std(DbTx tx, String prefix, TemporalAccessor date, int digits) {
        return format(prefix, date, digits, next(tx, prefix + "-" + ym(date)));
    }

    private static String format(String prefix, TemporalAccessor date, int digits, int seq) {
        var s = Integer.toString(seq);
        if (s.length() < digits) s = "0".repeat(digits - s.length()) + s;
        return prefix + "-" + ym(date) + "-" + s;
    }
}
