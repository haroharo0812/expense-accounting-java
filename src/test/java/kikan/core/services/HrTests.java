package kikan.core.services;

import kikan.core.Dec;
import kikan.core.models.Assignment;
import kikan.core.models.AssignmentWorkload;
import kikan.core.models.Codes;
import kikan.core.models.Employee;
import kikan.core.models.EmployeeHistory;
import kikan.core.models.EmployeePay;
import kikan.core.models.InsuranceGrade;
import kikan.core.models.PayItem;
import kikan.core.models.Payroll;
import kikan.core.models.PayrollDetail;
import kikan.core.models.WithholdingSlip;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 人事・給与・人員手配のモデルと計算 (C# 版 HrTests.cs)。
 * PayrollCalculatorTests は基盤班の PayrollCalculatorTest に移してある。
 */
class HrTests {

    static void assertDec(long expected, BigDecimal actual) {
        assertEquals(0, BigDecimal.valueOf(expected).compareTo(actual), "期待 " + expected + " / 実際 " + actual);
    }

    static void assertDec(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual), "期待 " + expected + " / 実際 " + actual);
    }

    /*================================================================
     * EmployeeModelTests
     *==============================================================*/

    @Nested
    class EmployeeModelTests {
        private Employee employee(LocalDate birth, LocalDate hire) {
            var e = new Employee();
            e.employeeNo = "E0001";
            e.lastName = "山田";
            e.firstName = "一郎";
            e.lastNameKana = "ヤマダ";
            e.firstNameKana = "イチロウ";
            e.birthDate = birth;
            e.hireDate = hire != null ? hire : LocalDate.of(2016, 4, 1);
            return e;
        }

        private Employee employee() {
            return employee(null, null);
        }

        @Test
        void 氏名と表示名を組み立てる() {
            var e = employee();

            assertEquals("山田 一郎", e.fullName());
            assertEquals("ヤマダ イチロウ", e.fullNameKana());
            assertEquals("E0001 山田 一郎", e.displayName());
        }

        @Test
        void フリガナが無ければ空にする() {
            var e = employee();
            e.lastNameKana = null;
            e.firstNameKana = null;

            assertEquals("", e.fullNameKana());
        }

        @Test
        void 誕生日の前後で年齢が変わる() {
            var e = employee(LocalDate.of(1986, 6, 15), null);

            assertEquals(39, e.ageAt(LocalDate.of(2026, 6, 14)));   // 誕生日の前日
            assertEquals(40, e.ageAt(LocalDate.of(2026, 6, 15)));   // 誕生日
        }

        @Test
        void 生年月日が無ければ年齢は求めない() {
            assertNull(employee().ageAt(LocalDate.now()));
        }

        @Test
        void 勤続年数は退職日で止まる() {
            var e = employee(null, LocalDate.of(2016, 4, 1));
            assertEquals(10, e.serviceYearsAt(LocalDate.of(2026, 4, 1)));

            e.retireDate = LocalDate.of(2020, 3, 31);
            assertEquals(3, e.serviceYearsAt(LocalDate.of(2026, 4, 1)));
        }

        @Test
        void 扶養親族の数は配偶者を含める() {
            var e = employee();
            e.dependentCount = 2;
            e.hasSpouse = true;

            assertEquals(3, e.dependentTotal());
        }

        @Test
        void 在籍している社員だけを給与計算の対象にする() {
            var e = employee();

            e.status = Codes.EmpActive;
            assertTrue(e.isPayrollTarget());

            e.status = Codes.EmpLeave;
            assertFalse(e.isPayrollTarget());

            e.status = Codes.EmpRetired;
            assertFalse(e.isPayrollTarget());
        }

        @Test
        void 雇用区分と在籍状況の表示名を返す() {
            assertEquals("正社員", Codes.employmentTypeName(Codes.EmpRegular));
            assertEquals("パート・アルバイト", Codes.employmentTypeName(Codes.EmpPart));
            assertEquals("休職", Codes.employeeStatusName(Codes.EmpLeave));
            assertEquals("女性", Codes.genderName(Codes.GenderFemale));
            assertEquals("", Codes.genderName(null));
            assertEquals("昇格", Codes.hrEventName(Codes.HrPromote));
        }

        @Test
        void 異動の内容を1行にまとめる() {
            var h = new EmployeeHistory();
            h.deptName = "工事部";
            h.positionName = "部長";
            h.basicSalary = new BigDecimal("520000");

            assertEquals("工事部 / 部長 / 基本給 520,000 円", h.changeText());
        }

        @Test
        void 内容が無ければ空にする() {
            assertEquals("", new EmployeeHistory().changeText());
        }
    }

    /*================================================================
     * PayrollComputeTests
     *==============================================================*/

    @Nested
    class PayrollComputeTests {
        private static PayItem item(String code, String name, String type, int order) {
            var i = new PayItem();
            i.payItemCode = code;
            i.payItemName = name;
            i.itemType = type;
            i.displayOrder = order;
            return i;
        }

        static Map<String, PayItem> items() {
            var list = new ArrayList<PayItem>();
            list.add(item(Codes.ItemBasic, "基本給", Codes.PayEarning, 10));
            list.add(item(Codes.ItemPosition, "役職手当", Codes.PayEarning, 20));
            list.add(item("QUALIFY", "資格手当", Codes.PayEarning, 30));
            var family = item("FAMILY", "家族手当", Codes.PayEarning, 40);
            family.isOvertimeBase = false;
            list.add(family);
            var overtime = item(Codes.ItemOvertime, "時間外手当", Codes.PayEarning, 50);
            overtime.isOvertimeBase = false;
            list.add(overtime);
            var commute = item(Codes.ItemCommute, "通勤手当", Codes.PayEarning, 60);
            commute.isTaxable = false;
            commute.isOvertimeBase = false;
            list.add(commute);
            list.add(item(Codes.ItemHealth, "健康保険料", Codes.PayDeduction, 110));
            list.add(item(Codes.ItemPension, "厚生年金保険料", Codes.PayDeduction, 120));
            list.add(item(Codes.ItemEmpIns, "雇用保険料", Codes.PayDeduction, 130));
            list.add(item(Codes.ItemIncomeTax, "源泉所得税", Codes.PayDeduction, 140));
            list.add(item(Codes.ItemResTax, "住民税", Codes.PayDeduction, 150));
            list.add(item("OTHERDED", "その他控除", Codes.PayDeduction, 190));

            var map = new TreeMap<String, PayItem>(String.CASE_INSENSITIVE_ORDER);
            for (var i : list) map.put(i.payItemCode, i);
            return map;
        }

        private static InsuranceGrade grade(int no, Integer pensionNo, long standard, long lower, Long upper) {
            var g = new InsuranceGrade();
            g.gradeNo = no;
            g.pensionGradeNo = pensionNo;
            g.standardAmount = BigDecimal.valueOf(standard);
            g.lowerAmount = BigDecimal.valueOf(lower);
            g.upperAmount = upper == null ? null : BigDecimal.valueOf(upper);
            return g;
        }

        static List<InsuranceGrade> grades() {
            return List.of(
                    grade(22, 19, 300000, 290000, 310000L),
                    grade(28, 25, 440000, 425000, 455000L),
                    grade(35, 32, 650000, 635000, null));
        }

        static Employee employee() {
            var e = new Employee();
            e.employeeId = 4;
            e.employeeNo = "E0004";
            e.lastName = "田中";
            e.firstName = "二郎";
            e.birthDate = LocalDate.of(1988, 11, 5);
            e.basicSalary = new BigDecimal("330000");
            e.positionAllowance = new BigDecimal("15000");
            e.commuteAllowance = new BigDecimal("16000");
            e.dependentCount = 1;
            e.hasSpouse = true;
            e.residentTax = new BigDecimal("18000");
            var p = new EmployeePay();
            p.payItemCode = "QUALIFY";
            p.amount = new BigDecimal("20000");
            e.fixedPays.add(p);
            return e;
        }

        private static final LocalDate PayDate = LocalDate.of(2026, 9, 25);

        private static PayrollDetail compute(Employee e, long overtimeHours, long otherDeduction) {
            return PayrollService.compute(e, new PayrollRates(), grades(), items(),
                    PayDate, BigDecimal.valueOf(overtimeHours), BigDecimal.valueOf(otherDeduction));
        }

        @Test
        void 支給と控除を積み上げて差引支給額を出す() {
            var d = compute(employee(), 20, 0);

            // 330,000 + 15,000 + 20,000 + 57,032 (時間外) + 16,000 (通勤) = 438,032
            assertDec(438032, d.totalEarning);
            assertDec(422032, d.taxableEarning);            // 通勤手当は課税しない
            assertDec(16000, d.nonTaxableEarning());
            assertDec(440000, d.insuranceBase);
            assertDec(21956, d.healthInsurance);
            assertDec(40260, d.pensionInsurance);
            assertDec(2409, d.employmentInsurance);
            assertDec(18000, d.residentTax);
            assertEquals(0, d.totalEarning.subtract(d.totalDeduction).compareTo(d.netPay));
        }

        @Test
        void 支給合計は支給の明細の合計と一致する() {
            var d = compute(employee(), 20, 0);

            assertEquals(0, d.totalEarning.compareTo(Dec.sum(d.earnings(), l -> l.amount)));
            assertEquals(0, d.totalDeduction.compareTo(Dec.sum(d.deductions(), l -> l.amount)));
        }

        @Test
        void 通勤手当は社会保険の算定基礎には入れる() {
            var e = employee();
            e.commuteAllowance = BigDecimal.ZERO;

            var withCommute = compute(employee(), 0, 0);
            var without = compute(e, 0, 0);

            // 365,000 (通勤なし) と 381,000 (通勤あり) で、どちらも同じ等級に入る
            assertEquals(0, withCommute.insuranceBase.compareTo(without.insuranceBase));
            assertDec(16000, withCommute.totalEarning.subtract(without.totalEarning));
            assertDec(0, withCommute.taxableEarning.subtract(without.taxableEarning));
        }

        @Test
        void 通勤手当と家族手当は割増賃金の基礎から外す() {
            var e = employee();
            var p = new EmployeePay();
            p.payItemCode = "FAMILY";
            p.amount = new BigDecimal("20000");
            e.fixedPays.add(p);

            var d = compute(e, 20, 0);

            // 家族手当を足しても時間外手当は変わらない
            assertDec(57032, d.earnings().stream().filter(l -> l.payItemCode.equals(Codes.ItemOvertime)).findFirst().orElseThrow().amount);
        }

        @Test
        void 管理監督者には時間外手当を付けない() {
            var e = employee();
            e.isManagerPosition = true;

            var d = compute(e, 20, 0);

            assertTrue(d.lines.stream().noneMatch(l -> l.payItemCode.equals(Codes.ItemOvertime)));
        }

        @Test
        void 加入していない保険の保険料は0にする() {
            var e = employee();
            e.healthInsured = false;
            e.pensionInsured = false;
            e.employmentInsured = false;

            var d = compute(e, 0, 0);

            assertDec(0, d.healthInsurance);
            assertDec(0, d.pensionInsurance);
            assertDec(0, d.employmentInsurance);
            assertDec(0, d.socialInsurance());
        }

        @Test
        void 基本給と役職手当は固定手当から二重に足さない() {
            var e = employee();
            var b = new EmployeePay();
            b.payItemCode = Codes.ItemBasic;
            b.amount = new BigDecimal("999999");
            e.fixedPays.add(b);
            var c = new EmployeePay();
            c.payItemCode = Codes.ItemCommute;
            c.amount = new BigDecimal("999999");
            e.fixedPays.add(c);

            var d = compute(e, 0, 0);

            assertDec(330000, d.earnings().stream().filter(l -> l.payItemCode.equals(Codes.ItemBasic)).findFirst().orElseThrow().amount);
            assertDec(16000, d.earnings().stream().filter(l -> l.payItemCode.equals(Codes.ItemCommute)).findFirst().orElseThrow().amount);
        }

        @Test
        void 期間の外の固定手当は支給しない() {
            var e = employee();
            e.fixedPays.clear();
            var p = new EmployeePay();
            p.payItemCode = "QUALIFY";
            p.amount = new BigDecimal("20000");
            p.validFrom = LocalDate.of(2026, 10, 1);
            e.fixedPays.add(p);

            var d = compute(e, 0, 0);

            assertTrue(d.lines.stream().noneMatch(l -> l.payItemCode.equals("QUALIFY")));
        }

        @Test
        void その他控除を差引支給額に反映する() {
            var withOther = compute(employee(), 0, 5000);
            var without = compute(employee(), 0, 0);

            assertDec(5000, withOther.totalDeduction.subtract(without.totalDeduction));
            assertDec(-5000, withOther.netPay.subtract(without.netPay));
        }
    }

    /*================================================================
     * PayrollModelTests
     *==============================================================*/

    @Nested
    class PayrollModelTests {
        @Test
        void 対象年月を読める形にする() {
            var p = new Payroll();
            p.periodYm = "202609";

            assertEquals("2026年9月分", p.periodText());
            assertEquals(LocalDate.of(2026, 9, 1), p.periodStart());
        }

        @Test
        void 確定した給与は編集できない() {
            var draft = new Payroll();
            draft.status = Codes.PayrollDraft;
            var fixed = new Payroll();
            fixed.status = Codes.PayrollFixed;

            assertTrue(draft.isEditable());
            assertFalse(fixed.isEditable());
            assertEquals("確定", Codes.payrollStatusName(Codes.PayrollFixed));
        }

        @Test
        void 社会保険料の合計を求める() {
            var d = new PayrollDetail();
            d.healthInsurance = new BigDecimal("21956");
            d.pensionInsurance = new BigDecimal("40260");
            d.employmentInsurance = new BigDecimal("2409");

            assertDec(64625, d.socialInsurance());
        }

        @Test
        void 源泉徴収票の課税所得はマイナスにしない() {
            var s = new WithholdingSlip();
            s.incomeAfterDeduction = new BigDecimal("1000000");
            s.deductionTotal = new BigDecimal("1500000");

            assertDec(0, s.taxableIncome());
        }

        @Test
        void 標準報酬月額の範囲は下限を含み上限を含まない() {
            var g = new InsuranceGrade();
            g.standardAmount = new BigDecimal("440000");
            g.lowerAmount = new BigDecimal("425000");
            g.upperAmount = new BigDecimal("455000");

            assertTrue(g.matches(new BigDecimal("425000")));
            assertTrue(g.matches(new BigDecimal("454999")));
            assertFalse(g.matches(new BigDecimal("455000")));
            assertFalse(g.matches(new BigDecimal("424999")));
        }

        @Test
        void 上限のない等級は上がいくらでも当たる() {
            var g = new InsuranceGrade();
            g.standardAmount = new BigDecimal("1390000");
            g.lowerAmount = new BigDecimal("1355000");
            g.upperAmount = null;

            assertTrue(g.matches(new BigDecimal("9999999")));
            assertFalse(g.hasPension());
        }
    }

    /*================================================================
     * AssignmentModelTests
     *==============================================================*/

    @Nested
    class AssignmentModelTests {
        private Assignment assignment(LocalDate start, LocalDate end, int rate) {
            var a = new Assignment();
            a.targetType = Codes.AsgProject;
            a.targetId = 1;
            a.employeeId = 1;
            a.startDate = start;
            a.endDate = end;
            a.allocationRate = rate;
            a.status = Codes.AsgConfirmed;
            return a;
        }

        private Assignment assignment(LocalDate start, LocalDate end) {
            return assignment(start, end, 100);
        }

        @Test
        void 手配の日数は両端を含める() {
            assertEquals(1, assignment(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 1)).days());
            assertEquals(30, assignment(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 30)).days());
        }

        @Test
        void 稼働率を加味した延べ日数を求める() {
            assertDec(5, assignment(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 10), 50).manDays());
        }

        @Test
        void 期間が重なるかを判定する() {
            var a = assignment(LocalDate.of(2026, 9, 10), LocalDate.of(2026, 9, 20));

            assertTrue(a.overlaps(LocalDate.of(2026, 9, 20), LocalDate.of(2026, 9, 30)));   // 端が接する
            assertTrue(a.overlaps(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 10)));
            assertFalse(a.overlaps(LocalDate.of(2026, 9, 21), LocalDate.of(2026, 9, 30)));
            assertFalse(a.overlaps(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 9)));
        }

        @Test
        void 上限をこえた手配だけを重複とみなす() {
            var a = assignment(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 30), 50);

            a.overlapRate = 100;
            assertFalse(a.isOverBooked(100));

            a.overlapRate = 150;
            assertTrue(a.isOverBooked(100));
        }

        @Test
        void 取消した手配は重複に数えない() {
            var a = assignment(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 30));
            a.status = Codes.AsgCanceled;
            a.overlapRate = 200;

            assertFalse(a.isOverBooked(100));
            assertFalse(a.isActive());
        }

        @Test
        void 完了した手配は編集できない() {
            var a = assignment(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 30));

            a.status = Codes.AsgPlanned;
            assertTrue(a.isEditable());

            a.status = Codes.AsgDone;
            assertFalse(a.isEditable());
        }

        @Test
        void 対象と状態の表示名を返す() {
            assertEquals("工事", Codes.assignTargetName(Codes.AsgProject));
            assertEquals("製造ロット", Codes.assignTargetName(Codes.AsgLot));
            assertEquals("作業依頼", Codes.assignTargetName(Codes.AsgTask));
            assertEquals("予定", Codes.assignStatusName(Codes.AsgPlanned));
        }

        @Test
        void 手配のない社員は空きとして扱う() {
            assertTrue(new AssignmentWorkload().isFree());
            var w = new AssignmentWorkload();
            w.count = 1;
            assertFalse(w.isFree());
        }
    }
}
