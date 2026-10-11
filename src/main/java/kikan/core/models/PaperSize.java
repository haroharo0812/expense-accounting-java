package kikan.core.models;

/** 用紙。幅・高さはミリ。 */
public final class PaperSize {
    public String code = "";
    public String name = "";
    public double widthMm;
    public double heightMm;

    private static PaperSize of(String code, String name, double widthMm, double heightMm) {
        var p = new PaperSize();
        p.code = code;
        p.name = name;
        p.widthMm = widthMm;
        p.heightMm = heightMm;
        return p;
    }

    public static final PaperSize[] All = {
        of("A3", "A3", 297, 420),
        of("A4", "A4", 210, 297),
        of("A5", "A5", 148, 210),
        of("B4", "B4 (JIS)", 257, 364),
        of("B5", "B5 (JIS)", 182, 257),
        of("LETTER", "レター", 215.9, 279.4),
    };

    public static PaperSize find(String code) {
        for (var p : All) if (p.code.equals(code)) return p;
        return All[1];
    }
}
