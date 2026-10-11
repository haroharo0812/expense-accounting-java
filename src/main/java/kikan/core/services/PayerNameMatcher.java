package kikan.core.services;

import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;

/**
 * 振込依頼人名の正規化と、似ている度合いの判定。
 *
 * 銀行から来る名義は、同じ相手でも書き方が揺れる。
 *
 *   ｶ)ﾔﾏﾀﾞｼｮｳｼﾞ   ｶﾌﾞｼｷｶﾞｲｼｬﾔﾏﾀﾞｼｮｳｼﾞ   ﾔﾏﾀﾞｼｮｳｼﾞ(ｶ
 *   ﾔﾏﾀﾞｼｮｳｼﾞ ｹｲﾘﾌﾞ        ﾔﾏﾀﾞｼｮｳｼﾞ.
 *
 * そこで<b>比べる前に同じ形へ寄せる</b>。
 *   ・全角・ひらがな → 半角カナ (ZenginWriter の変換を使う)
 *   ・法人格の表記 (ｶﾌﾞｼｷｶﾞｲｼｬ・ｶ)・(ｶ・ｶ) など) を落とす
 *   ・空白・記号・長音を落とす
 *
 * 落としすぎると別の会社まで同じ形になるため、
 * <b>法人格と区切り記号だけ</b>に留めている (部署名などは残す)。
 */
public final class PayerNameMatcher {
    private PayerNameMatcher() { }

    /**
     * 突合に使う形に直す。
     * 空や記号だけの場合は空文字を返す (空どうしは一致させない)。
     */
    public static String normalize(String name) {
        if (name == null || name.isBlank()) return "";

        // 半角カナ・半角英数に揃える (全銀で使う文字の集合と同じ)
        var text = ZenginWriter.toHalfWidthKana(name).toUpperCase(Locale.ROOT);

        text = foldSmallKana(text);
        text = removeCorporateForms(text);

        // 残った区切り・記号・長音を落とす
        var sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (isWhiteSpace(c)) continue;
            if (c == '.' || c == ',' || c == '-' || c == '/' || c == '(' || c == ')' || c == '\\'
                    || c == '･' || c == '｡' || c == '､' || c == 'ｰ') continue;
            sb.append(c);
        }

        return sb.toString();
    }

    /** C# の char.IsWhiteSpace。 */
    private static boolean isWhiteSpace(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '\u0085';
    }

    /*================================================================
     * 小書きカナ
     *==============================================================*/

    /**
     * 小書きのカナを大書きに寄せる。
     *
     * 全銀では小書きを使わないため、全角から変換すると
     * 「ショウジ」→「ｼﾖｳｼﾞ」になる。一方、はじめから半角で来た
     * 「ｼｮｳｼﾞ」はそのまま残る。同じ会社なのに形が違ってしまうので、
     * どちらも大書きに寄せて揃える。
     */
    private static String foldSmallKana(String text) {
        var sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            sb.append(switch (c) {
                case 'ｧ' -> 'ｱ';
                case 'ｨ' -> 'ｲ';
                case 'ｩ' -> 'ｳ';
                case 'ｪ' -> 'ｴ';
                case 'ｫ' -> 'ｵ';
                case 'ｬ' -> 'ﾔ';
                case 'ｭ' -> 'ﾕ';
                case 'ｮ' -> 'ﾖ';
                case 'ｯ' -> 'ﾂ';
                default -> c;
            });
        }
        return sb.toString();
    }

    /*================================================================
     * 法人格
     *==============================================================*/

    /**
     * 法人格の書き方。銀行によって前に付いたり後ろに付いたりするので、
     * 位置を問わず落とす。
     */
    private static final String[] CorporateForms = buildCorporateForms();

    /**
     * 一覧そのものにも小書きの寄せをかけておく。
     * 名義の側は先に寄せてあるので、寄せていない綴りのままでは一致しない。
     */
    private static String[] buildCorporateForms() {
        var forms = new String[] {
            "ｶﾌﾞｼｷｶﾞｲｼｬ", "ﾕｳｹﾞﾝｶﾞｲｼｬ", "ｺﾞｳﾄﾞｳｶﾞｲｼｬ", "ｺﾞｳｼｶﾞｲｼｬ", "ｺﾞｳﾒｲｶﾞｲｼｬ",
            "ｲｯﾊﾟﾝｼｬﾀﾞﾝﾎｳｼﾞﾝ", "ｺｳｴｷｼｬﾀﾞﾝﾎｳｼﾞﾝ", "ｲｯﾊﾟﾝｻﾞｲﾀﾞﾝﾎｳｼﾞﾝ", "ｺｳｴｷｻﾞｲﾀﾞﾝﾎｳｼﾞﾝ",
            "ｲﾘｮｳﾎｳｼﾞﾝ", "ｼｬｶｲﾌｸｼﾎｳｼﾞﾝ", "ｶﾞｯｺｳﾎｳｼﾞﾝ", "ｼｭｳｷｮｳﾎｳｼﾞﾝ", "ﾄｸﾃｲﾋｴｲﾘｶﾂﾄﾞｳﾎｳｼﾞﾝ",
            "ｼﾞｷﾞｮｳｷｮｳﾄﾞｳｸﾐｱｲ", "ｷｮｳﾄﾞｳｸﾐｱｲ",
        };

        /* 長いものから落とす。「ｷｮｳﾄﾞｳｸﾐｱｲ」を先に落とすと
           「ｼﾞｷﾞｮｳｷｮｳﾄﾞｳｸﾐｱｲ」の残りかすが出るため。 */
        return Arrays.stream(forms).map(PayerNameMatcher::foldSmallKana)
                .sorted(Comparator.comparingInt(String::length).reversed())
                .toArray(String[]::new);
    }

    /** 括弧などで略した書き方。「(ｶ」「ｶ)」「ｶ.」の形で出てくる。 */
    private static final String[] ShortForms = { "ｶ", "ﾕ", "ｼ", "ｻﾞ", "ｲ", "ﾄ", "ﾒ", "ｹﾞ", "ｺﾞ" };

    private static String removeCorporateForms(String text) {
        for (var form : CorporateForms) {
            text = text.replace(form, "");
        }

        /* 括弧付きの略記。「(ｶ)」「(ｶ」「ｶ)」の 3 通りが出てくる。
           1 文字だけの略記を無条件に落とすと社名の一部まで消えるため、
           必ず括弧か区切りとセットで判定する。 */
        for (var s : ShortForms) {
            text = text.replace("(" + s + ")", "")
                       .replace("(" + s, "")
                       .replace(s + ")", "");
        }

        return text;
    }

    /*================================================================
     * 似ている度合い
     *==============================================================*/

    /**
     * 0〜100 で返す。100 は完全一致。
     *
     * 基準は編集距離 (レーベンシュタイン距離) で、
     * <b>片方がもう片方を丸ごと含む場合は底上げ</b>する。
     * 「ﾔﾏﾀﾞｼｮｳｼﾞ」と「ﾔﾏﾀﾞｼｮｳｼﾞｹｲﾘﾌﾞ」のような、
     * 部署名が付いただけのものを拾いたいため。
     */
    public static int similarity(String a, String b) {
        var x = normalize(a);
        var y = normalize(b);

        if (x.isEmpty() || y.isEmpty()) return 0;
        if (x.equals(y)) return 100;

        var distance = editDistance(x, y);
        var longer = Math.max(x.length(), y.length());
        var score = (int) Math.rint((1.0 - (double) distance / longer) * 100);

        if (x.contains(y) || y.contains(x)) {
            /* 含んでいる場合は、短いほうの長さが効くようにする。
               2 文字が 10 文字に含まれるだけでは高くならない。 */
            var shorter = Math.min(x.length(), y.length());
            var contained = (int) Math.rint((double) shorter / longer * 100);
            score = Math.max(score, Math.max(contained, 60));
        }

        return Math.clamp(score, 0, 100);
    }

    /**
     * 編集距離。2 行だけ持って回す (名義はせいぜい 40 文字なので、これで十分)。
     */
    public static int editDistance(String a, String b) {
        if (a.isEmpty()) return b.length();
        if (b.isEmpty()) return a.length();

        var prev = new int[b.length() + 1];
        var curr = new int[b.length() + 1];

        for (int j = 0; j <= b.length(); j++) prev[j] = j;

        for (int i = 1; i <= a.length(); i++) {
            curr[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                curr[j] = Math.min(Math.min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            var t = prev;
            prev = curr;
            curr = t;
        }

        return prev[b.length()];
    }
}
