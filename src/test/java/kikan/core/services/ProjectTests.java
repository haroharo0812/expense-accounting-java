package kikan.core.services;

import kikan.core.models.Allocation;
import kikan.core.models.AllocationLine;
import kikan.core.models.Codes;
import kikan.core.models.Feature;
import kikan.core.models.Lot;
import kikan.core.models.LotProcess;
import kikan.core.models.Process;
import kikan.core.models.Project;
import kikan.core.models.ProjectBudget;
import kikan.core.models.ProjectBudgetLine;
import kikan.core.models.ProjectCostRow;
import kikan.core.models.ProjectProgress;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** C# の ProjectTests.cs (工事・実行予算・出来高・原価・配賦・製造・業態のモデル) を移したもの。 */
class ProjectTests {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static void assertDec(String expected, BigDecimal actual) {
        assertEquals(0, d(expected).compareTo(actual), "期待 " + expected + " / 実際 " + actual);
    }

    private static Project project(String status) {
        var p = new Project();
        p.status = status;
        return p;
    }

    @Nested
    class ProjectModelTests {
        @Test
        void 原価を計上できるのは受注と施工中だけ() {
            assertFalse(project(Codes.PjPlanned).acceptsCost());
            assertTrue(project(Codes.PjOrdered).acceptsCost());
            assertTrue(project(Codes.PjActive).acceptsCost());
            assertFalse(project(Codes.PjDone).acceptsCost());
            assertFalse(project(Codes.PjClosed).acceptsCost());
        }

        @Test
        void 精算済と中止の工事は編集できない() {
            assertTrue(project(Codes.PjActive).isEditable());
            assertFalse(project(Codes.PjClosed).isEditable());
            assertFalse(project(Codes.PjCanceled).isEditable());
        }

        @Test
        void JVの請負金額は出資比率で按分する() {
            var jv = new Project();
            jv.contractAmount = d("66000000");
            jv.isJv = true;
            jv.jvShareRate = d("60");
            assertDec("39600000", jv.selfContractAmount());

            var single = new Project();
            single.contractAmount = d("66000000");
            single.isJv = false;
            single.jvShareRate = d("60");
            assertDec("66000000", single.selfContractAmount());   // 単独なら按分しない
        }

        @Test
        void 工事進行基準かどうかを判定する() {
            var a = new Project();
            a.recognitionMethod = Codes.RecogPercentage;
            var b = new Project();
            b.recognitionMethod = Codes.RecogCompleted;
            assertTrue(a.isPercentage());
            assertFalse(b.isPercentage());
        }

        @Test
        void 状態と収益認識の表示名を返す() {
            assertEquals("施工中", Codes.projectStatusName(Codes.PjActive));
            assertEquals("完成", Codes.projectStatusName(Codes.PjDone));
            assertEquals("工事進行基準", Codes.recognitionName(Codes.RecogPercentage));
            assertEquals("材料費", Codes.costCategoryName(Codes.CostMaterial));
            assertEquals("外注費", Codes.costCategoryName(Codes.CostSubcon));
        }
    }

    @Nested
    class ProjectBudgetModelTests {
        private ProjectBudget budget(Object... categoryAndAmount) {
            var b = new ProjectBudget();
            var no = 1;
            for (int i = 0; i < categoryAndAmount.length; i += 2) {
                var l = new ProjectBudgetLine();
                l.lineNo = no++;
                l.costCategory = (String) categoryAndAmount[i];
                l.itemName = "明細";
                l.quantity = BigDecimal.ONE;
                l.unitPrice = d((String) categoryAndAmount[i + 1]);
                l.amount = d((String) categoryAndAmount[i + 1]);
                b.lines.add(l);
            }
            return b;
        }

        @Test
        void 原価区分ごとに集計できる() {
            var b = budget(
                    Codes.CostMaterial, "9900000",
                    Codes.CostMaterial, "2200000",
                    Codes.CostSubcon, "5500000",
                    Codes.CostLabor, "1120000");

            assertDec("12100000", b.amountOf(Codes.CostMaterial));
            assertDec("5500000", b.amountOf(Codes.CostSubcon));
            assertDec("1120000", b.amountOf(Codes.CostLabor));
            assertDec("0", b.amountOf(Codes.CostExpense));
        }

        @Test
        void 確定した予算は状態名が確定になる() {
            var a = new ProjectBudget();
            a.status = Codes.BudgetDraft;
            var b = new ProjectBudget();
            b.status = Codes.BudgetFixed;
            assertEquals("作成中", a.statusName());
            assertEquals("確定", b.statusName());
        }
    }

    @Nested
    class ProjectProgressModelTests {
        @Test
        void 当月の出来高は累計から前回累計を引いた額() {
            var g = new ProjectProgress();
            g.assessedAmount = d("12100000");
            g.previousAmount = d("6600000");
            assertDec("5500000", g.monthlyAmount());
        }

        @Test
        void 対象年月を読みやすい形にする() {
            var g = new ProjectProgress();
            g.periodYm = "202609";
            assertEquals("2026年09月", g.periodText());
        }
    }

    @Nested
    class ProjectCostRowTests {
        private ProjectCostRow row(String contract, String budget, String actual) {
            var r = new ProjectCostRow();
            r.contractAmount = d(contract);
            r.budgetAmount = d(budget);
            r.actualCost = d(actual);
            return r;
        }

        @Test
        void 予算の消化率と残りを求める() {
            var r = row("24200000", "17818182", "11695250");

            assertDec("65.6", r.costRate());
            assertDec("6122932", r.budgetRemaining());
            assertFalse(r.isOverBudget());
        }

        @Test
        void 予算超過を判定する() {
            var r = row("3300000", "2100000", "2255000");

            assertTrue(r.isOverBudget());
            assertDec("-155000", r.budgetRemaining());
        }

        @Test
        void 予算が0なら消化率は0にする() {
            assertDec("0", row("1000000", "0", "500000").costRate());
        }

        @Test
        void 見込み利益は請負金額から実行予算を引いた額() {
            assertDec("6381818", row("24200000", "17818182", "0").plannedProfit());
        }
    }

    @Nested
    class AllocationModelTests {
        @Test
        void 配賦比率をパーセントで表示する() {
            var line = new AllocationLine();
            line.ratio = d("0.333333");
            assertDec("33.33", line.ratioPercent());
        }

        @Test
        void 配賦基準の表示名を返す() {
            assertEquals("直接原価の比", Codes.basisTypeName(Codes.BasisCost));
            assertEquals("工数の比", Codes.basisTypeName(Codes.BasisLabor));
            assertEquals("均等", Codes.basisTypeName(Codes.BasisEqual));
        }

        @Test
        void 配賦の状態名を返す() {
            var a = new Allocation();
            a.status = Codes.AllocDraft;
            assertEquals("未計上", a.statusName());
            a.status = Codes.AllocPosted;
            assertEquals("計上済", a.statusName());
            a.status = Codes.AllocCanceled;
            assertEquals("取消", a.statusName());
        }
    }

    @Nested
    class LotModelTests {
        private Lot lot(String status, String planned, String completed) {
            var l = new Lot();
            l.status = status;
            l.plannedQty = d(planned);
            l.completedQty = d(completed);
            return l;
        }

        private LotProcess process(int lineNo, String status) {
            var p = new LotProcess();
            p.lineNo = lineNo;
            p.status = status;
            return p;
        }

        @Test
        void 編集できるのは計画と製造指示済だけ() {
            assertTrue(lot(Codes.LotPlanned, "1", "0").isEditable());
            assertTrue(lot(Codes.LotReleased, "1", "0").isEditable());
            assertFalse(lot(Codes.LotWip, "1", "0").isEditable());
            assertFalse(lot(Codes.LotFinished, "1", "1").isEditable());
        }

        @Test
        void 良品率を求める() {
            assertDec("90", lot(Codes.LotFinished, "10", "9").yieldRate());
            assertDec("0", lot(Codes.LotPlanned, "0", "0").yieldRate());
        }

        @Test
        void 工程の進捗は完了した数で表す() {
            var lot = lot(Codes.LotWip, "8", "0");
            lot.processes.addAll(List.of(
                    process(1, Codes.ProcDone),
                    process(2, Codes.ProcDone),
                    process(3, Codes.ProcWaiting),
                    process(4, Codes.ProcWaiting)));

            assertEquals("2 / 4", lot.processProgress());
            assertEquals(3, lot.nextProcess().lineNo);
        }

        @Test
        void 工程がなければ進捗は表示しない() {
            assertEquals("-", lot(Codes.LotPlanned, "1", "0").processProgress());
            assertNull(lot(Codes.LotPlanned, "1", "0").nextProcess());
        }

        @Test
        void 工程の実績時間と標準時間の差を出す() {
            var p = new LotProcess();
            p.planHours = d("4");
            p.actualHours = d("4.5");
            p.laborCost = d("15750");
            p.overheadCost = d("4500");

            assertDec("0.5", p.hourDifference());
            assertDec("20250", p.totalCost());
        }

        @Test
        void 状態の表示名を返す() {
            assertEquals("計画", Codes.lotStatusName(Codes.LotPlanned));
            assertEquals("仕掛", Codes.lotStatusName(Codes.LotWip));
            assertEquals("半製品", Codes.lotStatusName(Codes.LotSemi));
            assertEquals("製品", Codes.lotStatusName(Codes.LotFinished));
        }
    }

    @Nested
    class ProcessModelTests {
        @Test
        void 加工費は賃率と製造経費率の合計になる() {
            var p = new Process();
            p.hourlyRate = d("4200");
            p.overheadRate = d("1800");
            assertDec("6000", p.totalRate());
        }

        @Test
        void 在庫の状態名を返す() {
            assertEquals("材料", Codes.stockStateName(Codes.StockMaterial));
            assertEquals("仕掛品", Codes.stockStateName(Codes.StockWip));
            assertEquals("半製品", Codes.stockStateName(Codes.StockSemi));
            assertEquals("製品", Codes.stockStateName(Codes.StockFinished));
            assertEquals("入庫", Codes.moveTypeName(Codes.MoveIn));
            assertEquals("棚卸調整", Codes.moveTypeName(Codes.MoveAdjust));
        }
    }

    @Nested
    class BusinessTypeTests {
        private Feature feature(String businessType) {
            var f = new Feature();
            f.featureKey = "x";
            f.featureName = "機能";
            f.categoryName = "分類";
            f.businessType = businessType;
            return f;
        }

        @Test
        void 共通機能はどの業態でも使える() {
            var f = feature(null);

            assertTrue(f.isEnabledFor(List.of(Codes.BizRetail)));
            assertTrue(f.isEnabledFor(List.of()));
            assertEquals("共通", f.businessTypeName());
        }

        @Test
        void 業態の機能は有効な業態のときだけ使える() {
            var f = feature(Codes.BizConstruction);

            assertTrue(f.isEnabledFor(List.of(Codes.BizRetail, Codes.BizConstruction)));
            assertFalse(f.isEnabledFor(List.of(Codes.BizRetail)));
            assertEquals("工事", f.businessTypeName());
        }

        @Test
        void 業態の表示名を返す() {
            assertEquals("物販", Codes.businessTypeName(Codes.BizRetail));
            assertEquals("工事", Codes.businessTypeName(Codes.BizConstruction));
            assertEquals("製造", Codes.businessTypeName(Codes.BizManufacturing));
        }
    }
}
