package kikan.core;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.function.Function;

/**
 * BigDecimal の計算の補助 (C# の decimal 演算・Math.Round 等にあたる)。
 *
 * 注意:
 *  - C# の Math.Round(x) は「偶数丸め」(MidpointRounding.ToEven) が既定。{@link #round(BigDecimal)} もそうしている。
 *  - 比較は equals ではなく compareTo (2 と 2.00 は equals だと別物)。{@link #eq} を使う。
 *  - 割り算は {@link #div} (C# の decimal と同じく十分な桁で割る)。
 */
public final class Dec {
    private Dec() { }

    public static final BigDecimal ZERO = BigDecimal.ZERO;
    public static final BigDecimal ONE = BigDecimal.ONE;
    public static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** C# の decimal に近い精度 (28 桁) で割る。 */
    public static final MathContext MC = new MathContext(28, RoundingMode.HALF_EVEN);

    public static BigDecimal of(long v) {
        return BigDecimal.valueOf(v);
    }

    public static BigDecimal of(double v) {
        return BigDecimal.valueOf(v);
    }

    public static BigDecimal of(String v) {
        return new BigDecimal(v);
    }

    /** null を 0 にする (C# の x ?? 0m)。 */
    public static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    public static BigDecimal div(BigDecimal a, BigDecimal b) {
        return a.divide(b, MC).stripTrailingZeros();
    }

    public static BigDecimal div(BigDecimal a, long b) {
        return div(a, BigDecimal.valueOf(b));
    }

    /** C# の Math.Round(x) (偶数丸め)。 */
    public static BigDecimal round(BigDecimal v) {
        return v.setScale(0, RoundingMode.HALF_EVEN);
    }

    /** C# の Math.Round(x, digits) (偶数丸め)。 */
    public static BigDecimal round(BigDecimal v, int digits) {
        return v.setScale(digits, RoundingMode.HALF_EVEN);
    }

    /** C# の Math.Round(x, MidpointRounding.AwayFromZero) (四捨五入)。 */
    public static BigDecimal roundHalfUp(BigDecimal v) {
        return v.setScale(0, RoundingMode.HALF_UP);
    }

    public static BigDecimal roundHalfUp(BigDecimal v, int digits) {
        return v.setScale(digits, RoundingMode.HALF_UP);
    }

    /** C# の Math.Floor。 */
    public static BigDecimal floor(BigDecimal v) {
        return v.setScale(0, RoundingMode.FLOOR);
    }

    /** C# の Math.Ceiling。 */
    public static BigDecimal ceiling(BigDecimal v) {
        return v.setScale(0, RoundingMode.CEILING);
    }

    /** C# の Math.Truncate / decimal.Truncate (0 方向へ切り捨て)。 */
    public static BigDecimal truncate(BigDecimal v) {
        return v.setScale(0, RoundingMode.DOWN);
    }

    public static boolean eq(BigDecimal a, BigDecimal b) {
        if (a == null || b == null) return a == b;
        return a.compareTo(b) == 0;
    }

    public static boolean isZero(BigDecimal v) {
        return v == null || v.signum() == 0;
    }

    public static BigDecimal max(BigDecimal a, BigDecimal b) {
        return a.compareTo(b) >= 0 ? a : b;
    }

    public static BigDecimal min(BigDecimal a, BigDecimal b) {
        return a.compareTo(b) <= 0 ? a : b;
    }

    /** C# の list.Sum(x => x.Amount)。 */
    public static <T> BigDecimal sum(Collection<T> items, Function<T, BigDecimal> selector) {
        var total = BigDecimal.ZERO;
        if (items == null) return total;
        for (var item : items) {
            var v = selector.apply(item);
            if (v != null) total = total.add(v);
        }
        return total;
    }

    public static BigDecimal sum(Collection<BigDecimal> items) {
        return sum(items, x -> x);
    }

    /** 割合 (a / b)。b が 0 なら 0。 */
    public static BigDecimal ratio(BigDecimal a, BigDecimal b) {
        if (b == null || b.signum() == 0) return BigDecimal.ZERO;
        return div(a, b);
    }
}
