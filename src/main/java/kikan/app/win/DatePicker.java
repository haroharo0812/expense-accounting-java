package kikan.app.win;

import kikan.app.Ui;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JTextField;
import javax.swing.SwingConstants;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.GridLayout;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.KeyEvent;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

/**
 * 日付の入力 (C# の DateTimePicker、書式 yyyy/MM/dd)。右の ▼ でカレンダーを開く。
 * ↑↓ キーで日を増減できる。
 *
 * <pre>
 * C#: _from.Value = new DateTime(2026, 4, 1);  var d = _from.Value.Date;
 * Java: from.setValue(LocalDate.of(2026, 4, 1));  var d = from.getValue();
 * C#: _from.ValueChanged += ...                Java: from.onValueChanged(() -> ...)
 * C#: ShowCheckBox = true / Checked            Java: setShowCheckBox(true) / isChecked()
 * C#: CustomFormat = "HH:mm" (時刻)            Java: new DatePicker("HH:mm") と getTime()/setTime()
 * </pre>
 */
public class DatePicker extends JPanel {
    private final JTextField field = new JTextField();
    private final JButton drop = new JButton("");
    private final JCheckBox check = new JCheckBox();
    private final DateTimeFormatter format;
    private final boolean timeOnly;
    private LocalDate value = LocalDate.now();
    private LocalTime time = LocalTime.of(0, 0);
    private final List<Runnable> changed = new ArrayList<>();
    private LocalDate minDate = LocalDate.of(1753, 1, 1);
    private LocalDate maxDate = LocalDate.of(9998, 12, 31);

    public DatePicker() {
        this("yyyy/MM/dd");
    }

    public DatePicker(String pattern) {
        super(new BorderLayout());
        format = DateTimeFormatter.ofPattern(pattern);
        timeOnly = !pattern.contains("y") && !pattern.contains("d");
        setOpaque(false);
        setBorder(BorderFactory.createLineBorder(new Color(122, 122, 122)));
        field.setFont(Ui.FontBase);
        field.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 2));
        drop.setFont(Ui.iconFont(7f));
        drop.setMargin(new java.awt.Insets(0, 2, 0, 2));
        drop.setFocusable(false);
        drop.setBorder(BorderFactory.createMatteBorder(0, 1, 0, 0, new Color(200, 200, 200)));
        drop.setBackground(Color.WHITE);
        drop.setPreferredSize(new Dimension(22, 22));
        drop.setVisible(!timeOnly);
        check.setOpaque(false);
        check.setSelected(true);
        check.setVisible(false);
        check.addActionListener(e -> {
            field.setEnabled(check.isSelected());
            fire();
        });
        add(check, BorderLayout.WEST);
        add(field, BorderLayout.CENTER);
        add(drop, BorderLayout.EAST);
        field.setText(display());

        drop.addActionListener(e -> showCalendar());
        field.addFocusListener(new FocusAdapter() {
            @Override
            public void focusLost(FocusEvent e) {
                commitText();
            }
        });
        field.addActionListener(e -> commitText());
        field.addKeyListener(new java.awt.event.KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                if (e.getKeyCode() == KeyEvent.VK_UP) {
                    step(1);
                    e.consume();
                } else if (e.getKeyCode() == KeyEvent.VK_DOWN) {
                    if (e.isAltDown()) showCalendar();
                    else step(-1);
                    e.consume();
                }
            }
        });
    }

    public DatePicker(int width) {
        this();
        Win.width(this, width);
    }

    @Override
    public Dimension getPreferredSize() {
        return new Dimension(130, 25);
    }

    private void step(int delta) {
        if (timeOnly) setTime(time.plusMinutes(delta));
        else setValue(value.plusDays(delta));
    }

    private String display() {
        return timeOnly ? format.format(time) : format.format(timeOnly ? time : value.atTime(time));
    }

    private void commitText() {
        var text = field.getText().trim();
        try {
            if (timeOnly) {
                var t = LocalTime.parse(text, format);
                if (!t.equals(time)) {
                    time = t;
                    fire();
                }
            } else {
                var d = parse(text);
                if (d != null) setValue(d);
            }
        } catch (DateTimeParseException ignored) {
            // 読めない入力は元に戻す
        }
        field.setText(display());
    }

    /** yyyy/MM/dd, yyyy-MM-dd, yyyyMMdd, M/d (今年) を受け付ける。 */
    private static LocalDate parse(String text) {
        if (text.isEmpty()) return null;
        var s = text.replace('-', '/').replace('.', '/');
        try {
            if (s.matches("\\d{8}")) return LocalDate.of(Integer.parseInt(s.substring(0, 4)), Integer.parseInt(s.substring(4, 6)), Integer.parseInt(s.substring(6)));
            var parts = s.split("/");
            if (parts.length == 3) return LocalDate.of(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
            if (parts.length == 2) return LocalDate.of(LocalDate.now().getYear(), Integer.parseInt(parts[0]), Integer.parseInt(parts[1]));
        } catch (RuntimeException ignored) {
            return null;
        }
        return null;
    }

    /** 日付 (C# の Value.Date)。 */
    public LocalDate getValue() {
        return value;
    }

    /** 日付を設定する。変わったら ValueChanged が起きる (C# と同じ)。 */
    public void setValue(LocalDate d) {
        if (d == null) return;
        if (d.isBefore(minDate)) d = minDate;
        if (d.isAfter(maxDate)) d = maxDate;
        boolean diff = !d.equals(value);
        value = d;
        field.setText(display());
        if (diff) fire();
    }

    /** 日時で設定する (時刻部分は時刻だけの欄で使う)。 */
    public void setValue(LocalDateTime dt) {
        if (dt == null) return;
        time = dt.toLocalTime();
        setValue(dt.toLocalDate());
        field.setText(display());
    }

    /** 日時 (C# の Value)。 */
    public LocalDateTime getDateTime() {
        return value.atTime(time);
    }

    /** 時刻 (CustomFormat = "HH:mm" のとき)。 */
    public LocalTime getTime() {
        return time;
    }

    public void setTime(LocalTime t) {
        if (t == null) return;
        boolean diff = !t.equals(time);
        time = t;
        field.setText(display());
        if (diff) fire();
    }

    public void setMinDate(LocalDate d) {
        minDate = d;
    }

    public void setMaxDate(LocalDate d) {
        maxDate = d;
    }

    /** 左にチェックを出す (C# の ShowCheckBox)。チェックを外すと「日付なし」。 */
    public void setShowCheckBox(boolean show) {
        check.setVisible(show);
    }

    public boolean isChecked() {
        return !check.isVisible() || check.isSelected();
    }

    public void setChecked(boolean value) {
        check.setSelected(value);
        field.setEnabled(value);
    }

    /** チェックが付いていれば日付、外れていれば null (ShowCheckBox のとき)。 */
    public LocalDate getValueOrNull() {
        return isChecked() ? value : null;
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        field.setEnabled(enabled && isChecked());
        drop.setEnabled(enabled);
        check.setEnabled(enabled);
    }

    @Override
    public void setFont(java.awt.Font font) {
        super.setFont(font);
        if (field != null) field.setFont(font);
    }

    /** 値が変わったとき (C# の ValueChanged)。 */
    public void onValueChanged(Runnable handler) {
        changed.add(handler);
    }

    private void fire() {
        for (var h : List.copyOf(changed)) h.run();
    }

    /*--- カレンダー ---*/

    private void showCalendar() {
        if (!isEnabled()) return;
        commitText();
        var popup = new JPopupMenu();
        popup.setBorder(BorderFactory.createLineBorder(Ui.Border));
        var panel = new JPanel(new BorderLayout());
        panel.setBackground(Color.WHITE);
        var shown = new YearMonth[] {YearMonth.from(value)};
        var title = new JLabel("", SwingConstants.CENTER);
        title.setFont(Ui.FontBold);
        var prev = new JButton("◀");
        var next = new JButton("▶");
        for (var b : new JButton[] {prev, next}) {
            b.setFont(Ui.FontSub);
            b.setFocusable(false);
            b.setBorderPainted(false);
            b.setContentAreaFilled(false);
        }
        var head = new JPanel(new BorderLayout());
        head.setOpaque(false);
        head.add(prev, BorderLayout.WEST);
        head.add(title, BorderLayout.CENTER);
        head.add(next, BorderLayout.EAST);
        var grid = new JPanel(new GridLayout(7, 7, 2, 2));
        grid.setBackground(Color.WHITE);
        grid.setBorder(BorderFactory.createEmptyBorder(4, 6, 6, 6));
        Runnable[] render = new Runnable[1];
        render[0] = () -> {
            grid.removeAll();
            var ym = shown[0];
            title.setText(ym.getYear() + "年" + ym.getMonthValue() + "月");
            String[] names = {"日", "月", "火", "水", "木", "金", "土"};
            for (var n : names) {
                var l = new JLabel(n, SwingConstants.CENTER);
                l.setFont(Ui.FontSub);
                l.setForeground(Ui.TextSub);
                grid.add(l);
            }
            var first = ym.atDay(1);
            int lead = first.getDayOfWeek() == DayOfWeek.SUNDAY ? 0 : first.getDayOfWeek().getValue();
            var start = first.minusDays(lead);
            for (int i = 0; i < 42 - 7; i++) {
                var d = start.plusDays(i);
                var b = new JButton(String.valueOf(d.getDayOfMonth()));
                b.setFont(Ui.FontSub);
                b.setMargin(new java.awt.Insets(1, 1, 1, 1));
                b.setFocusable(false);
                b.setBorderPainted(d.equals(LocalDate.now()));
                b.setBorder(BorderFactory.createLineBorder(Ui.Primary));
                b.setContentAreaFilled(d.equals(value));
                b.setBackground(Ui.PrimaryLight);
                b.setForeground(!YearMonth.from(d).equals(ym) ? new Color(170, 170, 170)
                        : d.getDayOfWeek() == DayOfWeek.SUNDAY ? Ui.Danger
                        : d.getDayOfWeek() == DayOfWeek.SATURDAY ? Ui.Primary : Ui.TextMain);
                b.addActionListener(e -> {
                    popup.setVisible(false);
                    setValue(d);
                });
                grid.add(b);
            }
            grid.revalidate();
            grid.repaint();
        };
        prev.addActionListener(e -> {
            shown[0] = shown[0].minusMonths(1);
            render[0].run();
        });
        next.addActionListener(e -> {
            shown[0] = shown[0].plusMonths(1);
            render[0].run();
        });
        render[0].run();
        panel.add(head, BorderLayout.NORTH);
        panel.add(grid, BorderLayout.CENTER);
        panel.setPreferredSize(new Dimension(250, 230));
        popup.add(panel);
        popup.show(this, 0, getHeight());
    }
}
