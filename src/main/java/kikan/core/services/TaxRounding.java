package kikan.core.services;

/** 消費税の端数処理。 */
public enum TaxRounding {
    /** 切捨て (既定)。 */
    Floor,
    /** 四捨五入。 */
    Round,
    /** 切上げ。 */
    Ceiling,
}
