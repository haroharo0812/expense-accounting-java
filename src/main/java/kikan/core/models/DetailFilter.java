package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 明細検索の条件。
 * 使わない項目は null のままにすれば、その条件は素通しになる。
 */
public final class DetailFilter {
    public LocalDate from;
    public LocalDate to;

    /** 探す種類。空なら全部。 */
    public List<String> sources = new ArrayList<>();

    public String accountCode;
    public String accountFrom;
    public String accountTo;
    public String deptCode;
    public String partnerCode;
    public Integer projectId;
    public BigDecimal minAmount;
    public BigDecimal maxAmount;
    public String status;
    public String keyword;

    /** 返す最大件数。多すぎると画面が固まるため必ず掛ける。 */
    public int limit = 500;

    /**
     * 集計から降りてくるときの座標。
     * 会計年度と期間を入れると、日付の範囲に直してから探す。
     */
    public Integer fiscalYear;
    public Integer fromPeriod;
    public Integer toPeriod;
}
