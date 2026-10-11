package kikan.app;

import kikan.core.Fmt;
import kikan.core.data.AppSettings;
import kikan.core.data.Database;
import kikan.core.models.EdiCodes;
import kikan.core.models.EdiJobLog;
import kikan.core.services.AuditService;
import kikan.core.services.EdiService;
import kikan.core.services.MailNotifier;
import kikan.core.services.MasterService;
import kikan.core.services.PurchaseOrderService;
import kikan.core.services.QuotationService;

import java.io.FileOutputStream;
import java.io.FileDescriptor;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;

/**
 * EDI 連携のスケジュール実行 (コンソール版。C# の ExpenseAccounting.EdiRunner)。
 *
 * アプリを開いていなくても連携を動かすためのもので、Windows のタスクスケジューラに
 * 登録して使う。既定は「予定が来ている連携をすべて実行して終了」する動作。
 *
 * <pre>
 *   java -cp ... kikan.app.EdiRunner                    予定分をすべて実行して終了
 *   java -cp ... kikan.app.EdiRunner --interface EDI001 指定した連携を1件だけ実行 (予定に関係なく)
 *   java -cp ... kikan.app.EdiRunner --loop 60          60 秒ごとに予定分を実行し続ける (常駐)
 *   java -cp ... kikan.app.EdiRunner --list             登録されている連携を一覧表示
 * </pre>
 *
 * 終了コード : 0 = 正常 / 1 = 一部エラー / 2 = 失敗 / 3 = 起動エラー
 */
public final class EdiRunner {
    private EdiRunner() { }

    private static PrintStream out = System.out;

    public static void main(String[] args) {
        System.exit(run(args));
    }

    /** 実行して終了コードを返す (テストからも呼ぶ)。 */
    public static int run(String[] args) {
        // C# の Console.OutputEncoding = Encoding.UTF8
        out = new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8);

        try {
            var options = Options.parse(args);
            if (options.showHelp) {
                printHelp();
                return 0;
            }

            var settings = AppSettings.load();
            if (System.getProperty("kikan.edirunner.connection") != null) {
                // テスト用 : 接続先を差し替える (本番 DB に書き込まないため)
                settings = settings.copy();
                settings.connectionString = System.getProperty("kikan.edirunner.connection");
            }
            var db = new Database(settings.connectionString);

            var error = db.testConnection();
            if (error != null) {
                log("データベースに接続できません : " + error);
                return 3;
            }

            var audit = new AuditService(db);
            var master = new MasterService(db, audit);
            var quotation = new QuotationService(db, audit, master);
            var order = new PurchaseOrderService(db, audit, master, quotation);
            var mail = new MailNotifier(settings);
            var edi = new EdiService(db, audit, master, order, mail);

            if (options.list) {
                printList(edi, mail);
                return 0;
            }

            return options.loopSeconds != null
                    ? runLoop(edi, options.loopSeconds)
                    : runOnce(edi, master, options.interfaceCode);
        } catch (Exception ex) {
            log("起動時にエラーが発生しました : " + ex.getClass().getSimpleName() + " " + ex.getMessage());
            return 3;
        }
    }

    /*================================================================
     * 実行
     *==============================================================*/

    private static int runOnce(EdiService edi, MasterService master, String interfaceCode) {
        List<EdiJobLog> jobs;

        if (interfaceCode != null) {
            var def = edi.getInterface(interfaceCode);
            if (def == null) {
                log("連携 '" + interfaceCode + "' が見つかりません。");
                return 3;
            }

            var actor = master.getUser(def.runAsUserId);
            if (actor == null) {
                log("連携 '" + interfaceCode + "' の実行者 (UserId=" + def.runAsUserId + ") が見つかりません。");
                return 3;
            }

            log("連携 '" + def.interfaceCode + "' を実行します (" + def.interfaceName + ")");
            jobs = new ArrayList<>(List.of(edi.runNow(actor, interfaceCode)));
        } else {
            jobs = edi.runDue();
            if (jobs.isEmpty()) {
                log("実行予定の連携はありませんでした。");
                return 0;
            }
        }

        var worst = 0;
        for (var job : jobs) {
            log("[" + EdiCodes.statusName(job.status) + "] " + job.interfaceName + " (" + job.interfaceCode + ") : " + nz(job.message));

            for (var file : job.files) {
                log("    " + file.fileName + " : 行 " + file.recordCount + " / 取込 " + file.successCount + " / エラー " + file.errorCount);
                for (var e : file.errors.stream().limit(10).toList()) log("      " + e);
                if (file.errors.size() > 10) log("      ... 他 " + (file.errors.size() - 10) + " 件");
            }

            worst = Math.max(worst, switch (job.status) {
                case EdiCodes.StatusPartial -> 1;
                case EdiCodes.StatusFailed -> 2;
                default -> 0;
            });
        }

        return worst;
    }

    /** 常駐して一定間隔で実行する。Ctrl+C で止める。 */
    private static int runLoop(EdiService edi, int seconds) {
        var cancel = new CountDownLatch(1);
        var finished = new CountDownLatch(1);

        // C# の Console.CancelKeyPress (e.Cancel = true) : 実行中の処理を終えてから、終了コード 0 で抜ける
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            if (finished.getCount() == 0) return;
            cancel.countDown();
            log("停止を受け付けました。実行中の処理が終わったら終了します。");
            try {
                finished.await();
            } catch (InterruptedException ignored) {
                // そのまま終わる
            }
            out.flush();
            Runtime.getRuntime().halt(0);
        }));

        log(seconds + " 秒ごとに予定分を実行します。Ctrl+C で終了します。");

        while (cancel.getCount() > 0) {
            try {
                var jobs = edi.runDue();
                for (var job : jobs)
                    log("[" + EdiCodes.statusName(job.status) + "] " + job.interfaceName + " : " + nz(job.message));
            } catch (Exception ex) {
                // 1 回の失敗で常駐を止めない
                log("実行中にエラーが発生しました : " + ex.getClass().getSimpleName() + " " + ex.getMessage());
            }

            try {
                if (cancel.await(seconds, java.util.concurrent.TimeUnit.SECONDS)) break;
            } catch (InterruptedException ex) {
                break;
            }
        }

        log("終了しました。");
        finished.countDown();
        return 0;
    }

    private static void printList(EdiService edi, MailNotifier mail) {
        var list = edi.listInterfaces(false, true);

        out.println();
        out.println("  コード       連携名                 種別            スケジュール    次回予定           状態");
        out.println("  " + "-".repeat(100));

        for (var d : list) {
            out.println(
                    "  " + pad(d.interfaceCode, 12) + " " + pad(d.interfaceName, 22) + " " + pad(d.dataTypeName(), 15) + " "
                    + pad(d.scheduleText(), 15) + " " + pad(d.nextRunAt != null ? Fmt.d(d.nextRunAt, "MM/dd HH:mm") : "-", 18) + " "
                    + (d.isActive ? "有効" : "無効")
                    + (d.unsupported() == null ? "" : "  ※ 拡張枠 (未実装)"));
        }

        out.println();
        out.println(mail.isConfigured()
                ? "  メール通知 : 設定済"
                : "  メール通知 : 未設定 (" + mail.configurationProblem() + ")");
        out.println();
    }

    private static void printHelp() {
        out.println();
        out.println("  EDI 連携 スケジュール実行");
        out.println();
        out.println("    ExpenseAccounting.EdiRunner                     予定が来ている連携をすべて実行して終了");
        out.println("    ExpenseAccounting.EdiRunner --interface <コード> 指定した連携を1件だけ実行");
        out.println("    ExpenseAccounting.EdiRunner --loop [秒]          一定間隔で実行し続ける (既定 60 秒)");
        out.println("    ExpenseAccounting.EdiRunner --list               登録されている連携の一覧");
        out.println();
        out.println("  終了コード : 0=正常 / 1=一部エラー / 2=失敗 / 3=起動エラー");
        out.println("  接続先は実行ファイルと同じフォルダの appsettings.json を参照します。");
        out.println();
    }

    private static void log(String message) {
        out.println("[" + Fmt.d(LocalDateTime.now(), "yyyy/MM/dd HH:mm:ss") + "] " + message);
    }

    /** 全角を考慮せず、一覧の見た目をおおまかに揃えるだけの詰め物。 */
    private static String pad(String s, int width) {
        if (s == null) s = "";
        return s.length() >= width ? s.substring(0, width) : s + " ".repeat(width - s.length());
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /*================================================================
     * 引数
     *==============================================================*/

    static final class Options {
        String interfaceCode;
        Integer loopSeconds;
        boolean list;
        boolean showHelp;

        static Options parse(String[] args) {
            String code = null;
            Integer loop = null;
            var list = false;
            var help = false;

            for (var i = 0; i < args.length; i++) {
                switch (args[i].toLowerCase(Locale.ROOT)) {
                    case "--interface", "-i" -> {
                        if (i + 1 < args.length) code = args[++i];
                    }
                    case "--loop", "-l" -> {
                        var next = i + 1 < args.length ? tryInt(args[i + 1]) : null;
                        loop = next != null ? next : 60;
                        if (next != null) i++;
                    }
                    case "--list" -> list = true;
                    case "--help", "-h", "/?" -> help = true;
                    default -> { }
                }
            }

            var o = new Options();
            o.interfaceCode = code;
            o.loopSeconds = loop;
            o.list = list;
            o.showHelp = help;
            return o;
        }

        private static Integer tryInt(String s) {
            try {
                return Integer.parseInt(s.strip());
            } catch (NumberFormatException ex) {
                return null;
            }
        }
    }
}
