package kikan.app.win;

import kikan.app.Ui;
import kikan.app.UiHarness;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class NumericUpDownTest {
    @Test
    void 金額欄を作って値を出し入れできる() {
        UiHarness.onEdt(() -> {
            var n = Ui.money(130);
            n.setValue(new BigDecimal("12345"));
            assertEquals(0, n.getValue().compareTo(new BigDecimal("12345")));
            var tf = ((javax.swing.JSpinner.DefaultEditor) n.getEditor()).getTextField();
            assertTrue(tf.isEditable());
            assertEquals("12,345", tf.getText());
            n.setValue(new BigDecimal("-5"));
            assertEquals(0, n.getValue().signum());
            var changed = new int[1];
            n.onValueChanged(() -> changed[0]++);
            n.setValue(7L);
            assertEquals(1, changed[0]);
        });
    }
}
