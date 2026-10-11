package kikan.app.win;

import kikan.app.Ui;
import kikan.app.UiHarness;
import org.junit.jupiter.api.Test;

import javax.swing.JLabel;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** WinForms 互換の部品が C# と同じ動きをするか。 */
class WinComponentsTest {

    @Test
    void ドッキングは後から加えたものから端に沿う() {
        UiHarness.onEdt(() -> {
            var p = new WPanel();
            p.setSize(400, 300);
            var fill = new WPanel().dock(Dock.FILL);
            var bottom = new WPanel().dock(Dock.BOTTOM).height(40);
            var filter = new WPanel().dock(Dock.TOP).height(60);
            var header = new WPanel().dock(Dock.TOP).height(46);
            p.add(fill);
            p.add(bottom);
            p.add(filter);
            p.add(header);
            p.padding(10, 5, 10, 5);
            p.doLayout();
            assertEquals(5, header.getY());
            assertEquals(51, filter.getY());
            assertEquals(300 - 5 - 40, bottom.getY());
            assertEquals(111, fill.getY());
            assertEquals(300 - 5 - 40 - 111, fill.getHeight());
            assertEquals(380, fill.getWidth());
            var lbl = new JLabel("abc");
            Win.add(p, lbl, 14, 10);
            p.doLayout();
            assertEquals(14, lbl.getX());
            assertEquals(10, lbl.getY());
        });
    }

    @Test
    void 表に行を足し値と書式とタグを扱える() {
        UiHarness.onEdt(() -> {
            var g = Ui.grid();
            g.columns.addRange(Ui.col("No", "番号", 80), Ui.moneyCol("Amount", "金額"), Ui.col("D", "日付", 90, false, "yyyy/MM/dd"));
            var sel = new int[1];
            g.onSelectionChanged(() -> sel[0]++);
            int i = g.rows.add("A-1", new BigDecimal("-1234"), LocalDate.of(2026, 4, 1));
            g.rows.get(i).tag = 10;
            g.rows.add("A-2", new BigDecimal("500"), null);
            assertEquals(2, g.rows.count());
            assertEquals("△1,234", g.rows.get(0).cells("Amount").formattedValue());
            assertEquals("2026/04/01", g.rows.get(0).cells("D").formattedValue());
            // C# と同じく最初の行が現在行になる
            assertNotNull(g.getCurrentRow());
            assertEquals(10, g.currentTag());
            // 並べ替えで行そのものが並び替わる
            g.sort("Amount", false);
            assertEquals("A-2", g.rows.get(0).cells("No").getValue());
            var changed = new ArrayList<Integer>();
            g.onCellValueChanged(e -> changed.add(e.rowIndex));
            g.rows.get(1).cells("No").setValue("X");
            assertEquals(List.of(1), changed);
            g.rows.clear();
            assertEquals(0, g.rows.count());
            assertNull(g.getCurrentRow());
        });
    }

    @Test
    void 入力用の空行がある表() {
        UiHarness.onEdt(() -> {
            var g = Ui.grid();
            g.setReadOnly(false);
            g.columns.addRange(Ui.col("A", "A", 80), GridColumn.combo("B", "B", 80).items("x", "y"), GridColumn.check("C", "C", 40));
            g.setAllowUserToAddRows(true);
            assertEquals(1, g.rows.count());
            assertTrue(g.rows.get(0).isNewRow());
            g.rows.add("1", "x", true);
            assertEquals(2, g.rows.count());
            assertFalse(g.rows.get(0).isNewRow());
            assertTrue(g.rows.get(1).isNewRow());
            // 空行に入力すると本物の行になり、新しい空行が足される
            g.table().setValueAt("2", 1, 0);
            assertEquals(3, g.rows.count());
            assertFalse(g.rows.get(1).isNewRow());
            assertEquals("2", g.rows.get(1).cells("A").getValue());
        });
    }

    @Test
    void 選択欄と日付欄() {
        UiHarness.onEdt(() -> {
            var c = Ui.combo(120);
            var fired = new int[1];
            c.onSelectedIndexChanged(() -> fired[0]++);
            c.addItems("すべて", "下書き");
            assertEquals(-1, c.getSelectedIndex());
            c.setSelectedIndex(1);
            assertEquals("下書き", c.getText());
            assertEquals(1, fired[0]);
            c.setItems(List.of(1, 2, 3));
            assertEquals(0, c.getSelectedIndex());
            c.displayMember(x -> "#" + x);
            assertEquals("#1", c.getText());

            var d = Ui.datePicker();
            var dc = new int[1];
            d.onValueChanged(() -> dc[0]++);
            d.setValue(LocalDate.of(2026, 1, 31));
            assertEquals(LocalDate.of(2026, 1, 31), d.getValue());
            assertEquals(1, dc[0]);
        });
    }

    @Test
    void ダイアログの結果を設定すると閉じる() {
        UiHarness.onEdt(() -> {
            var f = new FormBase();
            f.clientSize(300, 200);
            var closed = new int[1];
            f.onFormClosed(() -> closed[0]++);
            f.setLocation(-3000, 0);
            f.showModeless(null);
            assertTrue(f.isVisible());
            f.setDialogResult(DialogResult.OK);
        });
        // invokeLater で閉じるので EDT を一巡させる
        UiHarness.onEdt(() -> { });
        UiHarness.onEdt(() -> {
            var f = new FormBase();
            f.onFormClosing(e -> e.cancel = true);
            f.setLocation(-3000, 0);
            f.showModeless(null);
            f.close();
            assertTrue(f.isVisible(), "FormClosing で止めたら閉じない");
            f.dispose();
        });
    }
}
