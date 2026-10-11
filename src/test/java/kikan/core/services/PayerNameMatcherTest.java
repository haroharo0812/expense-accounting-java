package kikan.core.services;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 振込依頼人名の正規化と、似ている度合いの検証 (C# 版 EbTests.cs の PayerNameMatcherTests)。
 *
 * ここが甘いと「同じ会社なのに毎回不明になる」か
 * 「違う会社に自動で付いてしまう」かのどちらかになる。
 * 前者は手間が増えるだけだが、後者は売掛金が誤って消える。
 * そのため<b>落としすぎない</b>ことを重点的に確かめる。
 */
class PayerNameMatcherTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "ｶ)ﾔﾏﾀﾞｼｮｳｼﾞ|ﾔﾏﾀﾞｼﾖｳｼﾞ",
        "(ｶ)ﾔﾏﾀﾞｼｮｳｼﾞ|ﾔﾏﾀﾞｼﾖｳｼﾞ",
        "(ｶﾔﾏﾀﾞｼｮｳｼﾞ|ﾔﾏﾀﾞｼﾖｳｼﾞ",
        "ﾔﾏﾀﾞｼｮｳｼﾞ(ｶ|ﾔﾏﾀﾞｼﾖｳｼﾞ",
        "ｶﾌﾞｼｷｶﾞｲｼｬﾔﾏﾀﾞｼｮｳｼﾞ|ﾔﾏﾀﾞｼﾖｳｼﾞ",
        "ﾕｳｹﾞﾝｶﾞｲｼｬﾔﾏﾀﾞｼｮｳｼﾞ|ﾔﾏﾀﾞｼﾖｳｼﾞ",
    })
    void 法人格の書き方が違っても_同じ形になる(String input, String expected) {
        assertEquals(expected, PayerNameMatcher.normalize(input));
    }

    @Test
    void 全角とひらがなと半角が_同じ形になる() {
        /* 銀行によって全角で来ることがある。
           全銀は小書きカナを使わないので、どれも大書き (ｼﾖｳｼﾞ) に寄せて揃える。
           揃えないと、同じ会社なのに一致しない。 */
        assertEquals("ﾔﾏﾀﾞｼﾖｳｼﾞ", PayerNameMatcher.normalize("ヤマダショウジ"));
        assertEquals("ﾔﾏﾀﾞｼﾖｳｼﾞ", PayerNameMatcher.normalize("やまだしょうじ"));
        assertEquals("ﾔﾏﾀﾞｼﾖｳｼﾞ", PayerNameMatcher.normalize("ﾔﾏﾀﾞｼｮｳｼﾞ"));

        // 3 つのどれとどれを比べても一致する
        assertEquals(100, PayerNameMatcher.similarity("ヤマダショウジ", "ﾔﾏﾀﾞｼｮｳｼﾞ"));
    }

    @Test
    void 空白と区切り記号は_落とす() {
        assertEquals("ﾔﾏﾀﾞｼﾖｳｼﾞ", PayerNameMatcher.normalize("ﾔﾏﾀﾞ ｼｮｳｼﾞ"));
        assertEquals("ﾔﾏﾀﾞｼﾖｳｼﾞ", PayerNameMatcher.normalize("ﾔﾏﾀﾞ･ｼｮｳｼﾞ"));
        assertEquals("ﾔﾏﾀﾞｼﾖｳｼﾞ", PayerNameMatcher.normalize("ﾔﾏﾀﾞｼｮｳｼﾞ."));
    }

    @Test
    void 漢字だけの名前は_突合に使えない() {
        assertEquals("", PayerNameMatcher.normalize("株式会社山田商事"));
        assertEquals(0, PayerNameMatcher.similarity("ﾔﾏﾀﾞｼﾖｳｼﾞ", "山田商事"));
    }

    @Test
    void 英数字は_大文字にそろえる() {
        assertEquals("ABCｼﾖｳｼﾞ", PayerNameMatcher.normalize("abcｼｮｳｼﾞ"));
        assertEquals("ABCｼﾖｳｼﾞ", PayerNameMatcher.normalize("ＡＢＣｼｮｳｼﾞ"));
    }

    @Test
    void 部署名は_落とさない() {
        assertEquals("ﾔﾏﾀﾞｼﾖｳｼﾞｹｲﾘﾌﾞ", PayerNameMatcher.normalize("ｶ)ﾔﾏﾀﾞｼｮｳｼﾞ ｹｲﾘﾌﾞ"));
    }

    @Test
    void 空や記号だけなら_空文字にする() {
        // 空どうしを一致させないため。一致させると全部が同じ相手になる
        assertEquals("", PayerNameMatcher.normalize(null));
        assertEquals("", PayerNameMatcher.normalize("   "));
        assertEquals("", PayerNameMatcher.normalize("()"));
    }

    @Test
    void 同じ名義は_100になる() {
        assertEquals(100, PayerNameMatcher.similarity("ｶ)ﾔﾏﾀﾞｼｮｳｼﾞ", "ﾔﾏﾀﾞｼｮｳｼﾞ"));
    }

    @Test
    void 部署名が付いただけなら_高い点になる() {
        var score = PayerNameMatcher.similarity("ﾔﾏﾀﾞｼｮｳｼﾞｹｲﾘﾌﾞ", "ﾔﾏﾀﾞｼｮｳｼﾞ");
        assertTrue(score >= 60, "部署名付きが拾えていません : " + score);
    }

    @Test
    void 一文字違いなら_高い点になる() {
        var score = PayerNameMatcher.similarity("ﾔﾏﾀﾞｼｮｳｼﾞ", "ﾔﾏﾀﾞｼｮｳﾃﾝ");
        assertTrue(score >= 55 && score <= 99, "score = " + score);
    }

    @Test
    void まったく別の名前は_低い点になる() {
        var score = PayerNameMatcher.similarity("ﾔﾏﾀﾞｼｮｳｼﾞ", "ｽｽﾞｷｹﾝｾﾂ");
        assertTrue(score < 40, "別の会社に点が付きすぎています : " + score);
    }

    @Test
    void 空とは_一致させない() {
        assertEquals(0, PayerNameMatcher.similarity("", "ﾔﾏﾀﾞｼｮｳｼﾞ"));
        assertEquals(0, PayerNameMatcher.similarity("ﾔﾏﾀﾞｼｮｳｼﾞ", null));
    }

    @Test
    void 短い名前が長い名前に含まれるだけでは_高くならない() {
        // 「ｱ」が「ｱｲｳｴｵｶｷｸｹｺ」に含まれるからといって、同じ相手ではない
        var score = PayerNameMatcher.similarity("ｱ", "ｱｲｳｴｵｶｷｸｹｺ");
        assertTrue(score < 70, "短すぎる一致を拾っています : " + score);
    }

    @Test
    void 編集距離は_よく知られた値と合う() {
        assertEquals(3, PayerNameMatcher.editDistance("kitten", "sitting"));
        assertEquals(0, PayerNameMatcher.editDistance("abc", "abc"));
        assertEquals(3, PayerNameMatcher.editDistance("", "abc"));
    }
}
