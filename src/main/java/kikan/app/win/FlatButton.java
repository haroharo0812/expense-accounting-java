package kikan.app.win;

import javax.swing.JButton;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;

/**
 * 平らなボタン (C# の Button { FlatStyle = Flat })。背景色・文字色・枠線の色を持つ。
 * マウスを乗せると少し明るく、押すと少し暗くなる (WinForms の Flat と同じ)。
 */
public class FlatButton extends JButton {
    private Color borderColor;

    public FlatButton(String text, Color back, Color fore, Color border) {
        super(text);
        setBackground(back);
        setForeground(fore);
        borderColor = border;
        setFocusPainted(false);
        setContentAreaFilled(false);
        setBorderPainted(false);
        setOpaque(false);
        setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        setRolloverEnabled(true);
        setMargin(new java.awt.Insets(0, 4, 0, 4));
    }

    public void setBorderColor(Color c) {
        borderColor = c;
        repaint();
    }

    @Override
    protected void paintComponent(Graphics g) {
        var g2 = (Graphics2D) g.create();
        try {
            var m = getModel();
            var bg = getBackground();
            if (!isEnabled()) bg = blend(bg, new Color(240, 240, 240), 0.5f);
            else if (m.isPressed()) bg = blend(bg, Color.BLACK, 0.12f);
            else if (m.isRollover()) bg = blend(bg, isLight(bg) ? new Color(0, 120, 215) : Color.WHITE, isLight(bg) ? 0.08f : 0.12f);
            g2.setColor(bg);
            g2.fillRect(0, 0, getWidth(), getHeight());
            if (borderColor != null) {
                g2.setColor(m.isRollover() && isEnabled() && isLight(getBackground()) ? new Color(0, 120, 215) : borderColor);
                g2.drawRect(0, 0, getWidth() - 1, getHeight() - 1);
            }
            if (hasFocus() && isEnabled()) {
                g2.setColor(new Color(0, 0, 0, 90));
                float[] dash = {1f, 1f};
                g2.setStroke(new java.awt.BasicStroke(1, java.awt.BasicStroke.CAP_BUTT, java.awt.BasicStroke.JOIN_MITER, 1f, dash, 0f));
                g2.drawRect(3, 3, getWidth() - 7, getHeight() - 7);
            }
        } finally {
            g2.dispose();
        }
        ((Graphics2D) g).setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB);
        if (!isEnabled()) {
            // 無効のときも色付きで読めるように (Swing の既定は彫り込み風になる)
            var old = getForeground();
            setForeground(new Color(160, 160, 160));
            super.paintComponent(g);
            setForeground(old);
            return;
        }
        super.paintComponent(g);
    }

    private static boolean isLight(Color c) {
        return (c.getRed() * 299 + c.getGreen() * 587 + c.getBlue() * 114) / 1000 > 160;
    }

    private static Color blend(Color a, Color b, float t) {
        return new Color(
                (int) (a.getRed() + (b.getRed() - a.getRed()) * t),
                (int) (a.getGreen() + (b.getGreen() - a.getGreen()) * t),
                (int) (a.getBlue() + (b.getBlue() - a.getBlue()) * t));
    }
}
