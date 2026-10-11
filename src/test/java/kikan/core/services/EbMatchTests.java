package kikan.core.services;

import kikan.core.models.EbCodes;
import kikan.core.models.EbLine;
import kikan.core.models.PartnerAccount;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/** 取引先の突き止め方の検証 (C# 版 EbTests.cs の EbMatchTests)。 */
class EbMatchTests {

    private static PartnerAccount account(String partner, String name, String accountNo) {
        var a = new PartnerAccount();
        a.accountId = Math.abs((partner + name).hashCode() % 10000) + 1;
        a.partnerCode = partner;
        a.payerName = name;
        a.normalizedName = PayerNameMatcher.normalize(name);
        a.accountNo = accountNo;
        a.isActive = true;
        return a;
    }

    private static PartnerAccount account(String partner, String name) {
        return account(partner, name, null);
    }

    private static EbLine line(String payer, String accountNo) {
        var l = new EbLine();
        l.payerName = payer;
        l.normalizedName = PayerNameMatcher.normalize(payer);
        l.payerAccountNo = accountNo;
        l.amount = new BigDecimal("100000");
        return l;
    }

    private static EbLine line(String payer) {
        return line(payer, null);
    }

    @Test
    void 名義が完全一致すれば_自動で確定する() {
        var accounts = new ArrayList<>(List.of(account("P001", "ｶ)ﾔﾏﾀﾞｼｮｳｼﾞ")));

        // 書き方が違っても、正規化すれば同じ
        var result = EbImportService.match(line("ｶﾌﾞｼｷｶﾞｲｼｬﾔﾏﾀﾞｼｮｳｼﾞ"), accounts);

        assertEquals(EbCodes.MatchAuto, result.status());
        assertEquals("P001", result.partnerCode());
    }

    @Test
    void 登録が無ければ_不明にする() {
        var result = EbImportService.match(line("ｽｽﾞｷｹﾝｾﾂ"), new ArrayList<>());

        assertEquals(EbCodes.MatchUnknown, result.status());
        assertNull(result.partnerCode());
    }

    @Test
    void 同じ名義が2社にあれば_自動で決めない() {
        /* ここで片方に付けてしまうと、売掛金が誤って消える。
           人が選ぶまで不明のままにする。 */
        var accounts = List.of(
                account("P001", "ﾔﾏﾀﾞｼｮｳｼﾞ"),
                account("P002", "ﾔﾏﾀﾞｼｮｳｼﾞ"));

        var result = EbImportService.match(line("ﾔﾏﾀﾞｼｮｳｼﾞ"), accounts);

        assertEquals(EbCodes.MatchUnknown, result.status());
        assertTrue(result.reason().contains("2 社"));
    }

    @Test
    void 口座まで一致すれば_同じ名義が2社にあっても決まる() {
        var accounts = List.of(
                account("P001", "ﾔﾏﾀﾞｼｮｳｼﾞ", "1234567"),
                account("P002", "ﾔﾏﾀﾞｼｮｳｼﾞ", "7654321"));

        var result = EbImportService.match(line("ﾔﾏﾀﾞｼｮｳｼﾞ", "1234567"), accounts);

        assertEquals(EbCodes.MatchAuto, result.status());
        assertEquals("P001", result.partnerCode());
    }

    @Test
    void 口座番号の先頭の0は_無視して比べる() {
        // ファイルによって 0 埋めの有無が違う
        var accounts = List.of(account("P001", "ﾔﾏﾀﾞｼｮｳｼﾞ", "1234567"));

        var result = EbImportService.match(line("ﾔﾏﾀﾞｼｮｳｼﾞ", "01234567"), accounts);

        assertEquals(EbCodes.MatchAuto, result.status());
    }

    @Test
    void 使用しない名義は_一致させない() {
        var accounts = List.of(account("P001", "ﾔﾏﾀﾞｼｮｳｼﾞ"));
        accounts.get(0).isActive = false;

        assertEquals(EbCodes.MatchUnknown, EbImportService.match(line("ﾔﾏﾀﾞｼｮｳｼﾞ"), accounts).status());
    }

    @Test
    void 振込依頼人名が空なら_不明にする() {
        var accounts = List.of(account("P001", "ﾔﾏﾀﾞｼｮｳｼﾞ"));

        var result = EbImportService.match(line("   "), accounts);

        assertEquals(EbCodes.MatchUnknown, result.status());
        assertTrue(result.reason().contains("振込依頼人名"));
    }

    @Test
    void コード値の名前が_すべて付いている() {
        for (var s : new String[] { EbCodes.MatchAuto, EbCodes.MatchConfirmed, EbCodes.MatchUnknown,
                                    EbCodes.MatchIgnored, EbCodes.MatchDone }) {
            assertNotEquals(s, EbCodes.matchStatusName(s));
        }

        for (var t : Stream.concat(Stream.of(EbCodes.DataTargets), Stream.of(EbCodes.HeaderTargets)).toList()) {
            assertEquals(t.name(), EbCodes.targetName(t.key()));
        }
    }

    @Test
    void 明細とヘッダーで_選べる受け皿が分かれている() {
        var data = Stream.of(EbCodes.targetsFor(EbCodes.RecordData)).map(EbCodes.Target::key).toList();
        var header = Stream.of(EbCodes.targetsFor(EbCodes.RecordHeader)).map(EbCodes.Target::key).toList();

        assertTrue(data.contains(EbCodes.PayerName));
        assertFalse(data.contains(EbCodes.SelfAccountNo));
        assertTrue(header.contains(EbCodes.SelfAccountNo));
    }
}
