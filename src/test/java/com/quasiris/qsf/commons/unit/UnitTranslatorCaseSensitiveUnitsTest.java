package com.quasiris.qsf.commons.unit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Units whose prefix depends on the case (m/M, n/N) only match their exact spelling.
 * All other units match regardless of case.
 */
class UnitTranslatorCaseSensitiveUnitsTest {

    /** unit, value, expected base unit, expected base value */
    private static final Object[][] CASES = {
            {"N", "5", "N", "5"},
            {"kN", "3", "N", "3000"},
            {"Nm", "40", "Nm", "40"},
            {"nm", "450", "mm", "0.00045"},
            {"mΩ", "250", "Ω", "0.25"},
            {"MΩ", "2", "Ω", "2000000"},
            {"mWh", "500", "Wh", "0.5"},
            {"MWh", "1.5", "Wh", "1500000"},
            {"mW", "200", "W", "0.2"},
            {"MW", "3", "W", "3000000"},
            {"mV", "500", "V", "0.5"},
            {"A", "16", "A", "16"},
            {"mA", "500", "A", "0.5"},
            {"ms", "250", "s", "0.25"},
            {"µm", "50", "mm", "0.05"},
            {"μm", "50", "mm", "0.05"},
    };

    @Test
    void caseSensitiveUnitsAreConvertedToBaseUnit() {
        List<Executable> checks = new ArrayList<>();
        for (Object[] c : CASES) {
            String unit = (String) c[0];
            BigDecimal value = new BigDecimal((String) c[1]);
            String expectedBaseUnit = (String) c[2];
            BigDecimal expectedBaseValue = new BigDecimal((String) c[3]);
            checks.add(() -> {
                UnitTranslator translator = new UnitTranslator(unit, value);
                assertTrue(translator.hasUnit(), "unknown unit " + unit);
                assertEquals(expectedBaseUnit, translator.getBaseUnit(), "base unit of " + unit);
                assertEquals(0, expectedBaseValue.compareTo(translator.getBaseValue()),
                        () -> value + " " + unit + " -> expected " + expectedBaseValue + " but was " + translator.getBaseValue());
            });
        }
        assertAll(checks);
    }

    @Test
    void milliAndMegaAreDistinguished() {
        assertEquals(0, new BigDecimal("0.001").compareTo(new UnitTranslator("mWh", BigDecimal.ONE).getBaseValue()));
        assertEquals(0, new BigDecimal("1000000").compareTo(new UnitTranslator("MWh", BigDecimal.ONE).getBaseValue()));
        assertEquals("mm", new UnitTranslator("nm").getBaseUnit());
        assertEquals("Nm", new UnitTranslator("Nm").getBaseUnit());
    }

    @Test
    void otherSpellingsOfCaseSensitiveUnitsAreUnknown() {
        for (String unit : new String[]{"mwh", "MWH", "Mwh", "mω", "MΩ ", "kn", "KN", "NM", "nM", "mv", "MV", "ma", "MA", "MS", "Ms", "a", "n", "mw"}) {
            assertFalse(new UnitTranslator(unit).hasUnit(), unit + " must not be known");
        }
    }

    @Test
    void caseInsensitiveUnitsStillMatchAnySpelling() {
        for (String unit : new String[]{"kg", "KG", "Kg", "GB", "gb", "kWh", "KWH", "kwh", "Wh", "WH", "W", "w", "V", "v", "kΩ", "KΩ", "MP", "mp", "MB", "mb"}) {
            assertTrue(new UnitTranslator(unit).hasUnit(), unit + " must be known");
        }
    }

    @Test
    void sortableStringForCaseSensitiveUnits() {
        UnitTranslator mwh = new UnitTranslator("MWh", new BigDecimal("1.5"));
        assertEquals("00001500000.0 MWh", mwh.toSortableString(11, 1, mwh.getOriginalUnit()));
        UnitTranslator ma = new UnitTranslator("mA", new BigDecimal("500"));
        assertEquals("0000000.500 A", ma.toSortableString(7, 3, ma.getBaseUnit()));

        UnitTranslator parsed = UnitTranslator.fromSortableStringWithOriginalUnit("00001500000.0 MWh");
        assertEquals("Wh", parsed.getBaseUnit());
        assertEquals("MWh", parsed.getOriginalUnit());
    }

    @Test
    void lookupDoesNotDependOnDefaultLocale() {
        Locale before = Locale.getDefault();
        try {
            Locale.setDefault(new Locale("tr", "TR"));
            assertTrue(new UnitTranslator("MIN").hasUnit(), "MIN must be known with Turkish locale");
            assertTrue(new UnitTranslator("PIXEL").hasUnit(), "PIXEL must be known with Turkish locale");
        } finally {
            Locale.setDefault(before);
        }
    }
}
