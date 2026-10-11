package kikan.core.models;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import kikan.core.Dec;

/**
 * 商品マスタ。
 *
 * 単品 (SINGLE) はそのまま仕入れて売る商品、セット品 (SET) は複数の商品を
 * 組み合わせて 1 つとして売る商品、加工品 (PROCESSED) は仕入れた商品に
 * 自社で手を加えて売る商品。セット品と加工品の原価は構成品の積み上げ + 加工費で求める。
 *
 * 金額は本システム共通の扱いに合わせてすべて税込。
 */
public final class Product {
    public String productCode = "";
    public String productName = "";
    public String productKana;
    public String productType = Codes.ProductSingle;
    public String categoryName;
    public String spec;
    public String unitName;

    /** 標準売価 (税込)。 */
    public BigDecimal standardPrice = BigDecimal.ZERO;

    /** 標準原価 (税込)。単品はこの値、セット品・加工品は構成品から積み上げる。 */
    public BigDecimal standardCost = BigDecimal.ZERO;

    /** 加工費 (税込)。セット品の組立費、加工品の加工賃。 */
    public BigDecimal processingCost = BigDecimal.ZERO;

    public String taxCode = "";
    public String purchaseTaxCode = "";
    public String salesAccountCode = "";
    public String purchaseAccountCode = "";
    public String remarks;
    public int displayOrder = 100;
    public boolean isActive = true;
    public byte[] rowVer;

    public List<ProductSupplier> suppliers = new ArrayList<>();
    public List<ProductComponent> components = new ArrayList<>();

    public String typeName() { return Codes.productTypeName(productType); }

    /** 構成品を持つ種別か (セット品・加工品)。 */
    public boolean isComposite() { return Codes.ProductSet.equals(productType) || Codes.ProductProcessed.equals(productType); }

    /** 既定の仕入先。未設定なら優先順位の最も高いもの。 */
    public ProductSupplier primarySupplier() {
        return suppliers.stream().filter(s -> s.isActive)
            .sorted(Comparator.comparing((ProductSupplier s) -> s.isPrimary, Comparator.reverseOrder())
                .thenComparingInt(s -> s.priority)
                .thenComparing(s -> s.purchasePrice))
            .findFirst().orElse(null);
    }

    /** 粗利 (税込ベースの目安)。原価の積み上げは ProductService で行う。 */
    public BigDecimal standardMargin() { return standardPrice.subtract(standardCost); }

    /** 粗利率 (%)。売価が 0 なら 0。 */
    public BigDecimal standardMarginRate() {
        return standardPrice.signum() == 0 ? BigDecimal.ZERO
            : Dec.roundHalfUp(Dec.div(standardMargin().multiply(Dec.HUNDRED), standardPrice), 1);
    }

    public String displayName() { return productCode + " " + productName; }

    @Override
    public String toString() { return displayName(); }
}
