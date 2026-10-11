package kikan.core.models;

import java.math.BigDecimal;
import kikan.core.Dec;
import kikan.core.Fmt;

/**
 * 大きさの書き方。
 *
 * 「524288 KB」と出しても大きさが掴めないので、桁に応じて単位を変える。
 * ブラウザ版も同じ規則にしてあり、テストで突き合わせている
 * (同じ数字が 2 つの版で違って見えると、どちらが正しいのか分からなくなる)。
 */
public final class SizeText {
    private SizeText() { }

    private static final BigDecimal K = BigDecimal.valueOf(1024);

    public static String of(long kb) {
        if (kb <= 0) return "0 KB";
        if (kb < 1024) return Fmt.n0(kb) + " KB";
        if (kb < 1024 * 1024) return Fmt.n(Dec.div(BigDecimal.valueOf(kb), K), "0.0") + " MB";
        return Fmt.n(Dec.div(Dec.div(BigDecimal.valueOf(kb), K), K), "0.00") + " GB";
    }

    /** 増減を符号つきで。減ったものは会計の慣行に合わせて △ で出す。 */
    public static String delta(long kb) {
        return kb == 0 ? "±0" : (kb > 0 ? "+" : "△") + of(Math.abs(kb));
    }
}
