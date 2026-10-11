package kikan.app.win;

import kikan.app.Ui;

import javax.swing.AbstractButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * C# の Form (ダイアログとして開く画面) にあたる。
 *
 * <pre>
 * C#: public sealed class XxxForm : Form { ... Text = "タイトル"; ClientSize = new Size(800, 600); Controls.Add(x); }
 *     using var f = new XxxForm(...); if (f.ShowDialog(this) == DialogResult.OK) ...
 * Java: public final class XxxForm extends FormBase { ... setText("タイトル"); clientSize(800, 600); add(x); }
 *     var f = new XxxForm(...); if (f.showDialog(this) == DialogResult.OK) ...
 * </pre>
 *
 * 中身 (contentPane) は {@link WPanel} なので、add した部品は Dock / Location どおりに並ぶ。
 * 閉じるときは {@link #setDialogResult(DialogResult)} してから {@link #close()}。
 * DialogResult を設定すると自動で閉じる (C# と同じ) ので、close() を省いてもよい。
 */
public class FormBase extends JDialog {

    private final WPanel content = new WPanel();
    private DialogResult dialogResult = DialogResult.NONE;
    private boolean closingByResult;
    private final List<Consumer<CloseEvent>> closingHandlers = new ArrayList<>();
    private final List<Runnable> closedHandlers = new ArrayList<>();
    private final List<Runnable> shownHandlers = new ArrayList<>();
    private boolean shownOnce;
    private boolean centerOnParent = true;
    private Dimension clientSize;

    /** C# の FormClosing の引数。cancel を true にすると閉じない。 */
    public static final class CloseEvent {
        public boolean cancel;
        public final DialogResult result;

        CloseEvent(DialogResult result) {
            this.result = result;
        }
    }

    public FormBase() {
        super(activeWindow(), Dialog.ModalityType.APPLICATION_MODAL);
        setContentPane(content);
        content.setBackground(Ui.Surface);
        content.setFont(Ui.FontBase);
        setFont(Ui.FontBase);
        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        Ui.applyIcon(this);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                if (dialogResult == DialogResult.NONE) dialogResult = DialogResult.CANCEL;
                tryClose();
            }

            @Override
            public void windowOpened(WindowEvent e) {
                if (shownOnce) return;
                shownOnce = true;
                for (var h : new ArrayList<>(shownHandlers)) h.run();
            }
        });
        // Esc は CancelButton が無くても閉じない (C# と同じ)。CancelButton を設定したときだけ。
    }

    /** いま前面にある画面。ダイアログの持ち主にする (後ろに隠れないように)。 */
    private static Window activeWindow() {
        var w = java.awt.KeyboardFocusManager.getCurrentKeyboardFocusManager().getActiveWindow();
        if (w != null && w.isShowing()) return w;
        for (var f : Window.getWindows()) if (f.isShowing() && f.isFocused()) return f;
        return null;
    }

    /** 中身 (C# の Form.Controls の入れ物)。 */
    public WPanel content() {
        return content;
    }

    /** タイトル (C# の Text)。 */
    public void setText(String text) {
        setTitle(text);
    }

    public String getText() {
        return getTitle();
    }

    /** 内側の大きさ (C# の ClientSize)。 */
    public void clientSize(int width, int height) {
        clientSize = new Dimension(width, height);
        content.setPreferredSize(clientSize);
        pack();
        content.setPreferredSize(null);
    }

    /** 最小の大きさ (C# の MinimumSize)。外枠を含む。 */
    public void minimumSize(int width, int height) {
        setMinimumSize(new Dimension(width, height));
    }

    /** 外枠を含む大きさ (C# の Size)。 */
    public void size(int width, int height) {
        setSize(width, height);
    }

    /** 余白 (C# の Form.Padding)。 */
    public void padding(int left, int top, int right, int bottom) {
        content.padding(left, top, right, bottom);
    }

    /** 背景色 (C# の BackColor)。 */
    public void backColor(Color c) {
        content.setBackground(c);
    }

    /** C# の Form.Font。 */
    public void font(Font f) {
        content.setFont(f);
    }

    /** 大きさを変えられるか (C# の FormBorderStyle = FixedDialog なら false)。 */
    public void sizable(boolean value) {
        setResizable(value);
    }

    /** 親の中央に出すか (C# の StartPosition = CenterParent)。false なら画面の中央。 */
    public void centerParent(boolean value) {
        centerOnParent = value;
    }

    /** Enter で押すボタン (C# の AcceptButton)。 */
    public void acceptButton(AbstractButton button) {
        getRootPane().setDefaultButton(button instanceof javax.swing.JButton jb ? jb : null);
    }

    /** Esc で押すボタン (C# の CancelButton)。押すと DialogResult.CANCEL で閉じる。 */
    public void cancelButton(AbstractButton button) {
        var key = KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0);
        getRootPane().registerKeyboardAction(e -> button.doClick(), key, JComponent.WHEN_IN_FOCUSED_WINDOW);
    }

    /** キー操作を画面全体で受ける (C# の KeyPreview + KeyDown)。 */
    public void onKey(KeyStroke key, Runnable action) {
        getRootPane().registerKeyboardAction(e -> action.run(), key, JComponent.WHEN_IN_FOCUSED_WINDOW);
    }

    public DialogResult getDialogResult() {
        return dialogResult;
    }

    /**
     * 結果を設定する。C# と同じく、ダイアログとして開いているときは NONE 以外を設定すると閉じる。
     */
    public void setDialogResult(DialogResult result) {
        dialogResult = result;
        if (result != DialogResult.NONE && isVisible() && !closingByResult) {
            SwingUtilities.invokeLater(this::tryClose);
        }
    }

    /** C# の FormClosing。e.cancel = true で閉じるのをやめる。 */
    public void onFormClosing(Consumer<CloseEvent> handler) {
        closingHandlers.add(handler);
    }

    /** C# の FormClosed。 */
    public void onFormClosed(Runnable handler) {
        closedHandlers.add(handler);
    }

    /** C# の Shown (初めて表示された直後)。 */
    public void onShown(Runnable handler) {
        shownHandlers.add(handler);
    }

    /** 閉じる (C# の Close)。FormClosing で止められることがある。 */
    public void close() {
        if (dialogResult == DialogResult.NONE) dialogResult = DialogResult.CANCEL;
        tryClose();
    }

    private void tryClose() {
        if (!isVisible() || closingByResult) return;
        var e = new CloseEvent(dialogResult);
        for (var h : new ArrayList<>(closingHandlers)) h.accept(e);
        if (e.cancel) {
            dialogResult = DialogResult.NONE;
            return;
        }
        closingByResult = true;
        try {
            setVisible(false);
            dispose();
            for (var h : new ArrayList<>(closedHandlers)) h.run();
        } finally {
            closingByResult = false;
        }
    }

    /** モーダルで開いて、閉じたときの結果を返す (C# の ShowDialog(owner))。 */
    public DialogResult showDialog(Component owner) {
        dialogResult = DialogResult.NONE;
        setModalityType(Dialog.ModalityType.APPLICATION_MODAL);
        prepareToShow(owner);
        setVisible(true);   // 閉じるまで戻らない
        return dialogResult;
    }

    public DialogResult showDialog() {
        return showDialog(null);
    }

    /** モードレスで開く (C# の Show)。 */
    public void showModeless(Component owner) {
        setModalityType(Dialog.ModalityType.MODELESS);
        prepareToShow(owner);
        setVisible(true);
    }

    private void prepareToShow(Component owner) {
        if (clientSize == null && getWidth() == 0) pack();
        var ownerWindow = owner == null ? null
                : owner instanceof Window w ? w : SwingUtilities.getWindowAncestor(owner);
        if (centerOnParent && ownerWindow != null && ownerWindow.isShowing()) setLocationRelativeTo(ownerWindow);
        else setLocationRelativeTo(null);
        // 画面からはみ出さないように
        var screen = getGraphicsConfiguration() != null ? getGraphicsConfiguration().getBounds() : null;
        if (screen != null) {
            int w = Math.min(getWidth(), screen.width);
            int h = Math.min(getHeight(), screen.height - 40);
            if (w != getWidth() || h != getHeight()) setSize(w, h);
            int x = Math.max(screen.x, Math.min(getX(), screen.x + screen.width - w));
            int y = Math.max(screen.y, Math.min(getY(), screen.y + screen.height - h - 40));
            setLocation(x, y);
        }
    }
}
