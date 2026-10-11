package kikan.core.models;

import java.math.BigDecimal;
import java.util.Arrays;
import kikan.core.Dec;

/*==================================================================
 * 建設業 29 業種のデモ
 *
 *   建設業法が定める許可業種は、一式 2 (土木一式・建築一式) と
 *   専門 27 の合わせて 29 業種。m_construction_type と同じ並び。
 *
 *   業種ごとに、その業種らしい工事名と実行予算の内訳を持たせてある。
 *   「とび・土工」で内装の予算が出てくるようなデモでは、
 *   見せられた側が中身を信用しない。
 *================================================================*/

/**
 * デモで作る工事 1 件。
 *
 * @param name     工事名
 * @param contract 受注金額 (税抜)
 * @param budget   実行予算の内訳 (原価区分・項目・数量・単位・単価)
 */
public record ConstructionDemoProject(
    String name,
    BigDecimal contract,
    ConstructionDemoProject.BudgetLine[] budget) {

    /** 実行予算の内訳 1 行 (C# のタプル (Category, Item, Qty, Unit, Price))。 */
    public record BudgetLine(String category, String item, BigDecimal qty, String unit, BigDecimal price) { }

    public BigDecimal budgetTotal() {
        return Dec.sum(Arrays.asList(budget), b -> b.qty().multiply(b.price()));
    }

    /** 予算に対する受注金額の粗利率 (%)。デモの数字が破綻していないかの目安。 */
    public BigDecimal marginRate() {
        return contract.signum() == 0
            ? BigDecimal.ZERO
            : Dec.round(Dec.div(contract.subtract(budgetTotal()).multiply(Dec.HUNDRED), contract), 1);
    }
}
