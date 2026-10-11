package kikan.core.models;

import java.math.BigDecimal;
import java.util.Arrays;
import kikan.core.Dec;

/** 業種 1 つぶんのデモの内容。 */
public final class ConstructionDemoPreset {
    public String constTypeCode = "";
    public String constTypeName = "";
    public ConstructionDemoProject[] projects = new ConstructionDemoProject[0];

    public BigDecimal totalContract() { return Dec.sum(Arrays.asList(projects), p -> p.contract()); }

    @Override
    public String toString() { return constTypeCode + " " + constTypeName + " (" + projects.length + " 件)"; }
}
