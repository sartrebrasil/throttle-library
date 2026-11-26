package com.example.throttle.plan;

/** Catálogo fixo, montado uma vez a partir do YAML. */
public final class FixedPlanCatalogSource implements PlanCatalogSource {

    private final PlanCatalog catalog;
    private final String defaultKey;

    public FixedPlanCatalogSource(PlanCatalog catalog, String defaultKey) {
        this.catalog = catalog;
        this.defaultKey = defaultKey;
    }

    @Override
    public PlanCatalog current() {
        return catalog;
    }

    @Override
    public String defaultKey() {
        return defaultKey;
    }
}
