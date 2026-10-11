package kikan.core.models;

/*====================================================================
 * EB データ (銀行の入出金明細) の取り込み
 *
 * 会社口座に振り込まれた入金を読み込み、振込依頼人名から取引先を突き止めて
 * 入金明細として登録するための型。
 *
 * DB の CHECK 制約 (db/08_eb_schema.sql) と一致させること。
 *==================================================================*/

/** EB 取り込みのコード値。 */
public final class EbCodes {
    private EbCodes() { }

    /** 割り付け先の項目 (C# のタプル (string Key, string Name))。 */
    public record Target(String key, String name) { }

    /*--- ファイルの形 ---*/
    public static final String FormatFixed = "FIXED";
    public static final String FormatCsv = "CSV";
    public static final String FormatTsv = "TSV";

    public static final String[] FileFormats = { FormatFixed, FormatCsv, FormatTsv };

    public static String fileFormatName(String f) {
        return switch (f) {
            case FormatFixed -> "固定長";
            case FormatCsv -> "CSV";
            case FormatTsv -> "TSV (タブ区切り)";
            case null, default -> f;
        };
    }

    /*--- 桁の数え方 ---*/
    public static final String UnitByte = "BYTE";
    public static final String UnitChar = "CHAR";

    public static final String[] LengthUnits = { UnitByte, UnitChar };

    public static String lengthUnitName(String u) {
        return switch (u) {
            case UnitByte -> "バイト";
            case UnitChar -> "文字";
            case null, default -> u;
        };
    }

    /*--- 行の種類 ---*/
    public static final String RecordData = "DATA";
    public static final String RecordHeader = "HEADER";

    public static final String[] RecordTypes = { RecordData, RecordHeader };

    public static String recordTypeName(String r) {
        return switch (r) {
            case RecordData -> "明細";
            case RecordHeader -> "ヘッダー";
            case null, default -> r;
        };
    }

    /*--- 項目の型 ---*/
    public static final String TypeString = "STRING";
    public static final String TypeKana = "KANA";
    public static final String TypeNumber = "NUMBER";
    public static final String TypeAmount = "AMOUNT";
    public static final String TypeDate = "DATE";

    public static final String[] DataTypes = { TypeString, TypeKana, TypeNumber, TypeAmount, TypeDate };

    public static String dataTypeName(String t) {
        return switch (t) {
            case TypeString -> "文字";
            case TypeKana -> "カナ";
            case TypeNumber -> "数値";
            case TypeAmount -> "金額";
            case TypeDate -> "日付";
            case null, default -> t;
        };
    }

    /*--- 突合の結果 ---*/
    public static final String MatchAuto = "AUTO";
    public static final String MatchConfirmed = "CONFIRMED";
    public static final String MatchUnknown = "UNKNOWN";
    public static final String MatchIgnored = "IGNORED";
    public static final String MatchDone = "DONE";

    public static String matchStatusName(String s) {
        return switch (s) {
            case MatchAuto -> "自動一致";
            case MatchConfirmed -> "確定";
            case MatchUnknown -> "不明";
            case MatchIgnored -> "対象外";
            case MatchDone -> "入金済";
            case null, default -> s;
        };
    }

    /*--- 名義の出どころ ---*/
    public static final String SourceManual = "MANUAL";
    public static final String SourceLearned = "LEARNED";

    public static String sourceName(String s) {
        return switch (s) {
            case SourceManual -> "手で登録";
            case SourceLearned -> "取込で学習";
            case null, default -> s;
        };
    }

    /*--- 取り込みの状態 ---*/
    public static final String ImportImported = "IMPORTED";
    public static final String ImportDone = "DONE";
    public static final String ImportCanceled = "CANCELED";

    public static String importStatusName(String s) {
        return switch (s) {
            case ImportImported -> "取込済";
            case ImportDone -> "処理済";
            case ImportCanceled -> "取消";
            case null, default -> s;
        };
    }

    /*================================================================
     * 取り込み先の論理項目
     *
     * ファイルの列や桁位置は銀行ごとに違うが、
     * 読み取ったあとの受け皿はここに挙げたものだけにする。
     *==============================================================*/

    public static final String ValueDate = "VALUE_DATE";
    public static final String StartDate = "START_DATE";
    public static final String InOut = "INOUT";
    public static final String Amount = "AMOUNT";
    public static final String TranType = "TRAN_TYPE";
    public static final String CheckNo = "CHECK_NO";
    public static final String PayerName = "PAYER_NAME";
    public static final String RemitBank = "REMIT_BANK";
    public static final String RemitBranch = "REMIT_BRANCH";
    public static final String Remarks = "REMARKS";
    public static final String RefNo = "REF_NO";
    public static final String EdiInfo = "EDI_INFO";

    /*--- 振込元の口座。CSV で付いてくる銀行がある ---*/
    public static final String PayerBankCode = "PAYER_BANK_CODE";
    public static final String PayerBranchCode = "PAYER_BRANCH_CODE";
    public static final String PayerAccountNo = "PAYER_ACCOUNT_NO";

    public static final String SelfBankCode = "SELF_BANK_CODE";
    public static final String SelfBankName = "SELF_BANK_NAME";
    public static final String SelfBranchCode = "SELF_BRANCH_CODE";
    public static final String SelfBranchName = "SELF_BRANCH_NAME";
    public static final String SelfAccountType = "SELF_ACCOUNT_TYPE";
    public static final String SelfAccountNo = "SELF_ACCOUNT_NO";
    public static final String SelfAccountName = "SELF_ACCOUNT_NAME";

    /** 明細行に割り付けられる項目。 */
    public static final Target[] DataTargets = {
        new Target(ValueDate, "勘定日"),
        new Target(StartDate, "起算日"),
        new Target(InOut, "入払区分"),
        new Target(Amount, "取引金額"),
        new Target(TranType, "取引区分"),
        new Target(CheckNo, "手形・小切手番号"),
        new Target(PayerName, "振込依頼人名"),
        new Target(RemitBank, "仕向銀行名"),
        new Target(RemitBranch, "仕向店名"),
        new Target(Remarks, "摘要"),
        new Target(RefNo, "照会番号"),
        new Target(EdiInfo, "EDI 情報"),
        new Target(PayerBankCode, "振込元 銀行番号"),
        new Target(PayerBranchCode, "振込元 支店番号"),
        new Target(PayerAccountNo, "振込元 口座番号"),
    };

    /** ヘッダー行に割り付けられる項目 (自社の口座)。 */
    public static final Target[] HeaderTargets = {
        new Target(SelfBankCode, "銀行番号"),
        new Target(SelfBankName, "銀行名"),
        new Target(SelfBranchCode, "支店番号"),
        new Target(SelfBranchName, "支店名"),
        new Target(SelfAccountType, "預金種目"),
        new Target(SelfAccountNo, "口座番号"),
        new Target(SelfAccountName, "口座名義人"),
    };

    public static String targetName(String key) {
        for (var t : DataTargets) if (t.key().equals(key)) return t.name();
        for (var t : HeaderTargets) if (t.key().equals(key)) return t.name();
        return key;
    }

    public static Target[] targetsFor(String recordType) {
        return RecordHeader.equals(recordType) ? HeaderTargets : DataTargets;
    }
}
