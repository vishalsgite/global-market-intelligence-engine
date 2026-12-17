package com.zerored.gmie.event;

import com.zerored.gmie.source.SourceCatalog.Category;
import java.util.Set;

/** Versioned vocabulary for synthetic structured claims. It contains no market-effect rules. */
public final class EventTaxonomy {
    public static final String VERSION = "gmie-event-taxonomy-v1";

    private EventTaxonomy() { }

    public enum Family {
        INDIAN_MONETARY, INDIAN_MACRO, FISCAL, REGULATION, INSTITUTIONAL, CORPORATE, GLOBAL_MARKET, GLOBAL_MACRO, GEOPOLITICAL
    }

    public enum Field {
        CALENDAR, REPO, CRR, STANCE, LIQUIDITY, INFLATION_OUTLOOK, GROWTH_OUTLOOK, GUIDANCE, STATEMENT,
        CPI_INDEX, INFLATION, GDP, OUTPUT, LABOUR, OTHER_MACRO,
        BUDGET, SPENDING, TAX, SECURITIES_TAX, BORROWING, DUTY, SECTOR_MEASURE,
        CIRCULAR, DERIVATIVES, MARGIN, POSITION_LIMIT, EXPIRY, CLOSURE, INFRASTRUCTURE, ADMINISTRATION,
        FPI_CASH, DII_CASH, DERIVATIVE_POSITION,
        EARNINGS, MANAGEMENT, CORPORATE_ACTION, MERGER, DISRUPTION, SECTOR,
        EQUITY, GIFT_NIFTY, USD_INR, BRENT, WTI, VOLATILITY, POLICY_RATE, TREASURY_YIELD,
        TRADE_RESTRICTION, SANCTION, DIPLOMACY, SUPPLY, ENERGY, FINANCIAL_STABILITY;

        boolean accepts(Category category) {
            return switch (this) {
                case CALENDAR -> category == Category.SCHEDULE;
                case REPO, CRR, CPI_INDEX, INFLATION, GDP, OUTPUT, LABOUR, OTHER_MACRO, POLICY_RATE, TREASURY_YIELD ->
                    category == Category.ECONOMIC;
                case EQUITY, GIFT_NIFTY, USD_INR, BRENT, WTI, VOLATILITY -> category == Category.MARKET;
                case FPI_CASH, DII_CASH, DERIVATIVE_POSITION -> category == Category.DELAYED_REPORT;
                default -> category == Category.PUBLICATION;
            };
        }
    }

    public enum Kind {
        SCHEDULED_MPC(Family.INDIAN_MONETARY, Field.CALENDAR, Field.REPO, Field.CRR, Field.STANCE, Field.LIQUIDITY,
                Field.INFLATION_OUTLOOK, Field.GROWTH_OUTLOOK, Field.GUIDANCE, Field.STATEMENT),
        OFF_CYCLE_MPC(Family.INDIAN_MONETARY, Field.REPO, Field.CRR, Field.STANCE, Field.LIQUIDITY,
                Field.INFLATION_OUTLOOK, Field.GROWTH_OUTLOOK, Field.GUIDANCE, Field.STATEMENT),
        CPI_RELEASE(Family.INDIAN_MACRO, Field.CALENDAR, Field.CPI_INDEX, Field.INFLATION),
        GDP_RELEASE(Family.INDIAN_MACRO, Field.CALENDAR, Field.GDP),
        OTHER_INDIAN_RELEASE(Family.INDIAN_MACRO, Field.CALENDAR, Field.OUTPUT, Field.LABOUR, Field.OTHER_MACRO),
        UNION_BUDGET(Family.FISCAL, Field.CALENDAR, Field.BUDGET, Field.SPENDING, Field.TAX, Field.SECURITIES_TAX,
                Field.BORROWING, Field.DUTY, Field.SECTOR_MEASURE),
        FISCAL_MEASURE(Family.FISCAL, Field.SPENDING, Field.TAX, Field.SECURITIES_TAX,
                Field.BORROWING, Field.DUTY, Field.SECTOR_MEASURE),
        REGULATORY_RULE(Family.REGULATION, Field.CIRCULAR, Field.DERIVATIVES, Field.MARGIN, Field.POSITION_LIMIT, Field.EXPIRY),
        MARKET_OPERATION(Family.REGULATION, Field.CLOSURE, Field.INFRASTRUCTURE, Field.ADMINISTRATION),
        INSTITUTIONAL_REPORT(Family.INSTITUTIONAL, Field.FPI_CASH, Field.DII_CASH, Field.DERIVATIVE_POSITION),
        CORPORATE_DISCLOSURE(Family.CORPORATE, Field.EARNINGS, Field.GUIDANCE, Field.MANAGEMENT, Field.CORPORATE_ACTION,
                Field.MERGER, Field.DISRUPTION),
        SECTOR_DEVELOPMENT(Family.CORPORATE, Field.SECTOR, Field.DISRUPTION),
        GLOBAL_OBSERVATION(Family.GLOBAL_MARKET, Field.EQUITY, Field.GIFT_NIFTY, Field.USD_INR, Field.BRENT, Field.WTI, Field.VOLATILITY),
        GLOBAL_MARKET_DEVELOPMENT(Family.GLOBAL_MARKET, Field.CLOSURE, Field.INFRASTRUCTURE, Field.FINANCIAL_STABILITY),
        US_POLICY(Family.GLOBAL_MACRO, Field.CALENDAR, Field.POLICY_RATE, Field.GUIDANCE, Field.STANCE, Field.STATEMENT),
        US_YIELDS(Family.GLOBAL_MACRO, Field.TREASURY_YIELD),
        US_MACRO_RELEASE(Family.GLOBAL_MACRO, Field.CALENDAR, Field.INFLATION, Field.GDP, Field.OUTPUT, Field.LABOUR, Field.OTHER_MACRO),
        INTERNATIONAL_DEVELOPMENT(Family.GEOPOLITICAL, Field.TRADE_RESTRICTION, Field.SANCTION, Field.DIPLOMACY,
                Field.SUPPLY, Field.ENERGY, Field.FINANCIAL_STABILITY);

        private final Family family;
        private final Set<Field> fields;

        Kind(Family family, Field... fields) {
            this.family = family;
            this.fields = Set.of(fields);
        }

        public Family family() { return family; }
        public Set<Field> fields() { return fields; }
    }

    public enum Stage { SCHEDULED, PROPOSAL, ANNOUNCED, APPROVED, NOTIFIED, PROVISIONAL, CONFIRMED, ROUTINE }
}
