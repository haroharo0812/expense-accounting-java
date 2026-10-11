package kikan.core.services;

import java.util.ArrayList;
import java.util.List;

/** 読み取った 1 ファイルぶん。 */
public final class EbReadResult {
    public EbRecord header;
    public final List<EbRecord> records = new ArrayList<>();
    public final List<String> warnings = new ArrayList<>();

    /** 明細でもヘッダーでもない行 (トレーラなど) の数。 */
    public int skippedCount;
}
