package kikan.core.models;

import java.util.List;

/** EDI 連携で使うコード値。実装済みのものと、拡張枠として用意したものを分けて持つ。 */
public final class EdiCodes {
    private EdiCodes() { }

    /*--- 方向 ---*/
    public static final String Inbound = "INBOUND";
    public static final String Outbound = "OUTBOUND";

    /*--- データ種別 ---*/
    /** 発注データを取り込んで発注を作る。 */
    public static final String DataPurchaseOrder = "PURCHASE_ORDER";

    /** 検収データを取り込んで、既存の発注を検収する (仕訳と債務が発生する)。 */
    public static final String DataOrderReceipt = "ORDER_RECEIPT";

    /*--- ファイル形式 ---*/
    public static final String FormatCsv = "CSV";
    public static final String FormatTsv = "TSV";
    public static final String FormatFixed = "FIXED";

    /*--- 文字コード ---*/
    public static final String EncodingUtf8 = "UTF-8";
    public static final String EncodingShiftJis = "SHIFT_JIS";

    /*--- 取得方法 ---*/
    /** ローカル / 共有フォルダ (実装済)。 */
    public static final String SourceLocalFolder = "LOCAL_FOLDER";

    /** 拡張枠 : 未実装。設定はできるが実行時に拒否する。 */
    public static final String SourceFtp = "FTP";
    public static final String SourceSftp = "SFTP";
    public static final String SourceHttps = "HTTPS";

    /*--- 取得後の処理 ---*/
    public static final String AfterMove = "MOVE";
    public static final String AfterDelete = "DELETE";
    public static final String AfterNone = "NONE";

    /*--- スケジュール ---*/
    public static final String ScheduleManual = "MANUAL";
    public static final String ScheduleInterval = "INTERVAL";
    public static final String ScheduleDaily = "DAILY";

    /*--- 項目の型 ---*/
    public static final String TypeString = "STRING";
    public static final String TypeNumber = "NUMBER";
    public static final String TypeAmount = "AMOUNT";
    public static final String TypeDate = "DATE";

    /*--- 実行状態 ---*/
    public static final String StatusRunning = "RUNNING";
    public static final String StatusSuccess = "SUCCESS";
    public static final String StatusPartial = "PARTIAL";
    public static final String StatusFailed = "FAILED";

    /*--- 実行の契機 ---*/
    public static final String TriggerSchedule = "SCHEDULE";
    public static final String TriggerManual = "MANUAL";

    /*--- 通知の状態 ---*/
    public static final String NotifySent = "SENT";
    public static final String NotifyFailed = "FAILED";
    public static final String NotifySkipped = "SKIPPED";

    /*================================================================
     * 取り込み先の論理項目 (レイアウトの TargetField)
     *==============================================================*/
    public static final class Target {
        private Target() { }

        /** 論理項目 1 つ (C# のタプル (string Field, string Name, bool Required))。 */
        public record Entry(String field, String name, boolean required) { }

        /*--- 共通 ---*/
        public static final String ExternalNo = "EXTERNAL_NO";
        public static final String PartnerCode = "PARTNER_CODE";
        public static final String DeptCode = "DEPT_CODE";
        public static final String Remarks = "REMARKS";

        /*--- 発注データ ---*/
        public static final String OrderDate = "ORDER_DATE";
        public static final String DeliveryDate = "DELIVERY_DATE";
        public static final String DeliveryPlace = "DELIVERY_PLACE";
        public static final String Title = "TITLE";
        public static final String ItemName = "ITEM_NAME";
        public static final String Spec = "SPEC";
        public static final String Quantity = "QUANTITY";
        public static final String UnitName = "UNIT_NAME";
        public static final String UnitPrice = "UNIT_PRICE";
        public static final String AccountCode = "ACCOUNT_CODE";
        public static final String TaxCode = "TAX_CODE";

        /*--- 検収データ ---*/
        public static final String OrderNo = "ORDER_NO";
        public static final String ReceivedDate = "RECEIVED_DATE";
        public static final String ReceiptNote = "RECEIPT_NOTE";

        /**
         * データ種別ごとに使える論理項目 (必須のものを先頭に置く)。
         * (C# の名前は For。Java の予約語なので forDataType にした)
         */
        public static List<Entry> forDataType(String dataType) {
            if (dataType == null) return List.of();
            return switch (dataType) {
                case DataPurchaseOrder -> List.of(
                    new Entry(ExternalNo, "先方伝票番号 (行のまとめキー)", true),
                    new Entry(PartnerCode, "取引先コード", true),
                    new Entry(OrderDate, "発注日", true),
                    new Entry(ItemName, "品名", true),
                    new Entry(Quantity, "数量", true),
                    new Entry(UnitPrice, "単価 (税込)", true),
                    new Entry(Title, "件名", false),
                    new Entry(DeptCode, "負担部門コード", false),
                    new Entry(DeliveryDate, "納期", false),
                    new Entry(DeliveryPlace, "納入場所", false),
                    new Entry(Spec, "仕様・型番", false),
                    new Entry(UnitName, "単位", false),
                    new Entry(AccountCode, "計上科目コード", false),
                    new Entry(TaxCode, "税区分コード", false),
                    new Entry(Remarks, "備考", false));
                case DataOrderReceipt -> List.of(
                    new Entry(OrderNo, "発注番号 (当社)", true),
                    new Entry(ReceivedDate, "検収日", true),
                    new Entry(ReceiptNote, "検収メモ", false));
                default -> List.of();
            };
        }
    }

    /*================================================================
     * 表示名
     *==============================================================*/

    public static String dataTypeName(String s) {
        return switch (s) {
            case DataPurchaseOrder -> "発注データの取込";
            case DataOrderReceipt -> "検収データの取込";
            case null, default -> s;
        };
    }

    public static String sourceTypeName(String s) {
        return switch (s) {
            case SourceLocalFolder -> "フォルダ (ローカル / 共有)";
            case SourceFtp -> "FTP (未実装)";
            case SourceSftp -> "SFTP (未実装)";
            case SourceHttps -> "HTTPS (未実装)";
            case null, default -> s;
        };
    }

    public static String scheduleTypeName(String s) {
        return switch (s) {
            case ScheduleManual -> "手動のみ";
            case ScheduleInterval -> "一定間隔";
            case ScheduleDaily -> "毎日";
            case null, default -> s;
        };
    }

    public static String afterActionName(String s) {
        return switch (s) {
            case AfterMove -> "処理済みフォルダへ移動";
            case AfterDelete -> "削除";
            case AfterNone -> "そのまま残す";
            case null, default -> s;
        };
    }

    public static String statusName(String s) {
        return switch (s) {
            case StatusRunning -> "実行中";
            case StatusSuccess -> "成功";
            case StatusPartial -> "一部エラー";
            case StatusFailed -> "失敗";
            case null, default -> s;
        };
    }

    public static String notifyStatusName(String s) {
        return switch (s) {
            case NotifySent -> "送信済";
            case NotifyFailed -> "送信失敗";
            case NotifySkipped -> "未送信";
            case null, default -> s;
        };
    }

    /** この取得方法が実装済みか。未実装のものは設定できても実行時に拒否する。 */
    public static boolean isSourceImplemented(String sourceType) { return SourceLocalFolder.equals(sourceType); }

    /** このデータ種別が実装済みか。 */
    public static boolean isDataTypeImplemented(String dataType) {
        return DataPurchaseOrder.equals(dataType) || DataOrderReceipt.equals(dataType);
    }
}
