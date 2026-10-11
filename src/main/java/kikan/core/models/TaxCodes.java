package kikan.core.models;

import java.math.BigDecimal;

/** 税務申告で使うコード値。 */
public final class TaxCodes {
    private TaxCodes() { }

    /*--- 消費税の課税方式 ---*/
    public static final String MethodGeneral = "GENERAL";
    public static final String MethodSimple = "SIMPLE";

    /*--- 申告書の種類 ---*/
    public static final String ReturnConsumption = "CONSUMPTION";
    public static final String ReturnCorporate = "CORPORATE";

    /*--- 申告書の状態 ---*/
    public static final String ReturnDraft = "DRAFT";
    public static final String ReturnFixed = "FIXED";

    /*--- 別表四の区分 ---*/
    public static final String AdjustAdd = "ADD";
    public static final String AdjustSubtract = "SUBTRACT";
    public static final String DispositionReserve = "RESERVE";
    public static final String DispositionOutflow = "OUTFLOW";

    /*--- 仕訳の消費税の端数処理 ---*/
    /** 明細ごとに端数処理する (既定)。 */
    public static final String CalcLine = "LINE";

    /** 伝票 (仕訳) 単位で、税区分ごとに端数処理する。 */
    public static final String CalcVoucher = "VOUCHER";

    /*--- 税区分の種別 (m_tax_class.TaxType) ---*/
    public static final int TypeOutOfScope = 0; // 対象外
    public static final int TypePurchase = 1; // 課税仕入
    public static final int TypeSales = 2; // 課税売上
    public static final int TypeExempt = 3; // 非課税
    public static final int TypeExport = 4; // 免税 (輸出)

    public static String methodName(String s) {
        if (s == null) return null;
        return switch (s) {
            case MethodGeneral -> "原則課税";
            case MethodSimple -> "簡易課税";
            default -> s;
        };
    }

    public static String returnTypeName(String s) {
        if (s == null) return null;
        return switch (s) {
            case ReturnConsumption -> "消費税申告書";
            case ReturnCorporate -> "法人税申告書";
            default -> s;
        };
    }

    public static String returnStatusName(String s) {
        if (s == null) return null;
        return switch (s) {
            case ReturnDraft -> "試算";
            case ReturnFixed -> "確定";
            default -> s;
        };
    }

    public static String calcModeName(String s) {
        if (s == null) return null;
        return switch (s) {
            case CalcLine -> "明細単位";
            case CalcVoucher -> "伝票単位";
            default -> s;
        };
    }

    public static String taxTypeName(int t) {
        return switch (t) {
            case TypeOutOfScope -> "対象外";
            case TypePurchase -> "課税仕入";
            case TypeSales -> "課税売上";
            case TypeExempt -> "非課税";
            case TypeExport -> "免税";
            default -> "";
        };
    }

    public static String dispositionName(String s) {
        if (s == null) return null;
        return switch (s) {
            case DispositionReserve -> "留保";
            case DispositionOutflow -> "社外流出";
            default -> s;
        };
    }

    /** 簡易課税のみなし仕入率。 */
    public static BigDecimal deemedPurchaseRate(int category) {
        return switch (category) {
            case 1 -> new BigDecimal("0.90");   // 卸売業
            case 2 -> new BigDecimal("0.80");   // 小売業
            case 3 -> new BigDecimal("0.70");   // 製造業・建設業
            case 4 -> new BigDecimal("0.60");   // その他 (飲食店業 等)
            case 5 -> new BigDecimal("0.50");   // サービス業
            case 6 -> new BigDecimal("0.40");   // 不動産業
            default -> new BigDecimal("0.50");
        };
    }

    public static String simpleCategoryName(int category) {
        return switch (category) {
            case 1 -> "第1種 卸売業 (90%)";
            case 2 -> "第2種 小売業 (80%)";
            case 3 -> "第3種 製造業・建設業 (70%)";
            case 4 -> "第4種 その他 (60%)";
            case 5 -> "第5種 サービス業 (50%)";
            case 6 -> "第6種 不動産業 (40%)";
            default -> "第" + category + "種";
        };
    }
}
