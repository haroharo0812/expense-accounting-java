package kikan.app.win;

import kikan.app.Ui;

import javax.swing.AbstractSpinnerModel;
import javax.swing.BorderFactory;
import javax.swing.JFormattedTextField;
import javax.swing.JSpinner;
import javax.swing.SwingConstants;
import javax.swing.text.DefaultFormatterFactory;
import javax.swing.text.NumberFormatter;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.ParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 数値の入力 (C# の NumericUpDown)。値は BigDecimal。
 *
 * <pre>
 * C#: _amount.Value = 1000m; var v = _amount.Value;   _amount.Maximum = 999_999_999m; _amount.DecimalPlaces = 0;
 * Java: amount.setValue(new BigDecimal("1000")); var v = amount.getValue();  amount.setMaximum(...); amount.setDecimalPlaces(0);
 * C#: _amount.ValueChanged += ...                Java: amount.onValueChanged(() -> ...)
 * </pre>
 * 範囲外の値を設定すると、C# は例外を投げるが、こちらは範囲内に収める。
 */
public class NumericUpDown extends JSpinner {
    private BigDecimal minimum = BigDecimal.ZERO;
    private BigDecimal maximum = BigDecimal.valueOf(100);
    private BigDecimal increment = BigDecimal.ONE;
    private int decimalPlaces;
    private boolean thousandsSeparator;
    private final List<Runnable> changed = new ArrayList<>();
    private final Model model;

    public NumericUpDown() {
        super();
        model = new Model();
        setModel(model);
        var editor = new JSpinner.DefaultEditor(this);
        editor.getTextField().setEditable(true);
        setEditor(editor);
        setFont(Ui.FontBase);
        setBorder(BorderFactory.createLineBorder(new java.awt.Color(122, 122, 122)));
        applyFormat();
        model.addChangeListener(e -> {
            for (var h : List.copyOf(changed)) h.run();
        });
    }

    @Override
    public java.awt.Dimension getPreferredSize() {
        var d = super.getPreferredSize();
        d.height = Math.max(d.height, 25);
        return d;
    }

    private final class Model extends AbstractSpinnerModel {
        BigDecimal value = BigDecimal.ZERO;

        @Override
        public Object getValue() {
            return value;
        }

        @Override
        public void setValue(Object v) {
            BigDecimal d;
            if (v instanceof BigDecimal b) d = b;
            else if (v instanceof Number n) d = n instanceof Double || n instanceof Float ? BigDecimal.valueOf(n.doubleValue()) : BigDecimal.valueOf(n.longValue());
            else if (v == null) d = minimum;
            else d = new BigDecimal(v.toString());
            d = clamp(d.setScale(decimalPlaces, RoundingMode.HALF_UP));
            if (d.compareTo(value) == 0 && d.scale() == value.scale()) return;
            boolean diff = d.compareTo(value) != 0;
            value = d;
            if (diff) fireStateChanged();
            else fireStateChanged();
        }

        @Override
        public Object getNextValue() {
            return clamp(value.add(increment));
        }

        @Override
        public Object getPreviousValue() {
            return clamp(value.subtract(increment));
        }
    }

    private BigDecimal clamp(BigDecimal d) {
        if (d.compareTo(minimum) < 0) return minimum;
        if (d.compareTo(maximum) > 0) return maximum;
        return d;
    }

    private void applyFormat() {
        var pattern = (thousandsSeparator ? "#,##0" : "0") + (decimalPlaces > 0 ? "." + "0".repeat(decimalPlaces) : "");
        var df = new DecimalFormat(pattern, DecimalFormatSymbols.getInstance(Locale.JAPAN));
        df.setParseBigDecimal(true);
        df.setRoundingMode(RoundingMode.HALF_UP);
        var fmt = new NumberFormatter(df) {
            @Override
            public Object stringToValue(String text) throws ParseException {
                var t = text == null ? "" : text.trim().replace("，", ",").replace("．", ".");
                if (t.isEmpty()) return minimum;
                // 全角数字も受け付ける
                var sb = new StringBuilder();
                for (char c : t.toCharArray()) sb.append(c >= '０' && c <= '９' ? (char) (c - '０' + '0') : c);
                return super.stringToValue(sb.toString());
            }
        };
        fmt.setValueClass(BigDecimal.class);
        fmt.setAllowsInvalid(true);
        fmt.setCommitsOnValidEdit(false);
        var tf = ((JSpinner.DefaultEditor) getEditor()).getTextField();
        tf.setFormatterFactory(new DefaultFormatterFactory(fmt));
        tf.setHorizontalAlignment(SwingConstants.RIGHT);
        tf.setFocusLostBehavior(JFormattedTextField.COMMIT_OR_REVERT);
        tf.setFont(getFont());
        tf.setValue(model.value);
    }

    public BigDecimal getValue() {
        // JSpinner のコンストラクタが model を作る前に呼ぶことがある
        return model == null ? BigDecimal.ZERO : model.value;
    }

    /** 値を設定する。範囲外なら範囲内に収める。 */
    public void setValue(BigDecimal v) {
        model.setValue(v == null ? minimum : v);
    }

    public void setValue(long v) {
        setValue(BigDecimal.valueOf(v));
    }

    @Override
    public void setValue(Object v) {
        if (model == null) return;
        model.setValue(v);
    }

    public BigDecimal getMinimum() {
        return minimum;
    }

    public void setMinimum(BigDecimal v) {
        // WinForms と同じく、最大より大きい最小を設定したら最大も合わせる
        minimum = v;
        if (maximum.compareTo(v) < 0) maximum = v;
        if (model.value.compareTo(v) < 0) model.setValue(v);
    }

    public void setMinimum(long v) {
        setMinimum(BigDecimal.valueOf(v));
    }

    public BigDecimal getMaximum() {
        return maximum;
    }

    public void setMaximum(BigDecimal v) {
        maximum = v;
        if (minimum.compareTo(v) > 0) minimum = v;
        if (model.value.compareTo(v) > 0) model.setValue(v);
    }

    public void setMaximum(long v) {
        setMaximum(BigDecimal.valueOf(v));
    }

    public void setIncrement(BigDecimal v) {
        increment = v;
    }

    public void setIncrement(long v) {
        increment = BigDecimal.valueOf(v);
    }

    public void setDecimalPlaces(int places) {
        decimalPlaces = places;
        applyFormat();
    }

    public void setThousandsSeparator(boolean value) {
        thousandsSeparator = value;
        applyFormat();
    }

    /** 右寄せ / 左寄せ (C# の TextAlign)。 */
    public void setTextAlignRight(boolean right) {
        ((JSpinner.DefaultEditor) getEditor()).getTextField().setHorizontalAlignment(right ? SwingConstants.RIGHT : SwingConstants.LEFT);
    }

    /** 入力欄の文字を確定する (フォーカスを外さずに値を読むとき)。 */
    public void commitEdit() {
        try {
            super.commitEdit();
        } catch (ParseException ignored) {
            // 読めない入力は元の値のまま
        }
    }

    @Override
    public void setFont(java.awt.Font font) {
        super.setFont(font);
        if (getEditor() instanceof JSpinner.DefaultEditor ed) ed.getTextField().setFont(font);
    }

    public void setReadOnly(boolean value) {
        ((JSpinner.DefaultEditor) getEditor()).getTextField().setEditable(!value);
    }

    /** 値が変わったとき (C# の ValueChanged)。 */
    public void onValueChanged(Runnable handler) {
        changed.add(handler);
    }
}
