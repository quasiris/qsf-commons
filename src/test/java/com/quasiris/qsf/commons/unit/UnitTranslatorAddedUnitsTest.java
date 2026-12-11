package com.quasiris.qsf.commons.unit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Units added for QSC-2629 (symbols only, no spelled-out names).
 */
class UnitTranslatorAddedUnitsTest {

    /** unit, value, expected base unit, expected base value */
    private static final Object[][] CASES = {
            {"\"", "2", "mm", "50.8"},

            {"cl", "33", "L", "0.33"},
            {"dl", "5", "L", "0.5"},
            {"hl", "2", "L", "200"},
            {"cm³", "500", "L", "0.5"},
            {"ccm", "125", "L", "0.125"},
            {"m³", "1.5", "L", "1500"},

            {"lm", "800", "lumen", "800"},
            {"MP", "12", "pixel", "12000000"},

            {"mm²", "1.5", "mm²", "1.5"},
            {"cm²", "2", "mm²", "200"},
            {"m²", "3", "mm²", "3000000"},
            {"qm", "3", "mm²", "3000000"},

            {"V", "230", "V", "230"},
            {"kV", "10", "V", "10000"},

            {"Wh", "50", "Wh", "50"},
            {"kWh", "1.2", "Wh", "1200"},

            {"Ω", "220", "Ω", "220"},
            {"kΩ", "4.7", "Ω", "4700"},

            {"Pa", "500", "Pa", "500"},
            {"kPa", "2", "Pa", "2000"},
            {"mbar", "1013", "Pa", "101300"},
            {"bar", "2.5", "Pa", "250000"},
            {"psi", "1", "Pa", "6894.757"},

            {"kN", "3", "N", "3000"},

            {"km/h", "25", "km/h", "25"},
            {"m/s", "10", "km/h", "36"},

            {"U/min", "1500", "U/min", "1500"},
            {"rpm", "1500", "U/min", "1500"},

            {"dB", "65", "dB", "65"},
            {"dB(A)", "42", "dB(A)", "42"},
            {"%", "15", "%", "15"},
    };

    @Test
    void addedUnitsAreConvertedToBaseUnit() {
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
    void sameQuantityInDifferentUnitsHasSameBaseValue() {
        assertEquals(0, new UnitTranslator("bar", new BigDecimal("1")).getBaseValue()
                .compareTo(new UnitTranslator("mbar", new BigDecimal("1000")).getBaseValue()));
        assertEquals(0, new UnitTranslator("kWh", new BigDecimal("1")).getBaseValue()
                .compareTo(new UnitTranslator("Wh", new BigDecimal("1000")).getBaseValue()));
        assertEquals(0, new UnitTranslator("m²", new BigDecimal("1")).getBaseValue()
                .compareTo(new UnitTranslator("cm²", new BigDecimal("10000")).getBaseValue()));
        assertEquals(0, new UnitTranslator("cl", new BigDecimal("33")).getBaseValue()
                .compareTo(new UnitTranslator("ml", new BigDecimal("330")).getBaseValue()));
    }

    @Test
    void sortableStringForAddedUnit() {
        UnitTranslator translator = new UnitTranslator("bar", new BigDecimal("2.5"));
        assertEquals("00000000250000.0 Pa", translator.toSortableString(14, 1, translator.getBaseUnit()));
    }

    @Test
    void unitsLeftOutAreUnknown() {
        for (String unit : new String[]{"cd", "a", "n", "kn"}) {
            assertFalse(new UnitTranslator(unit).hasUnit(), unit + " must not be known");
        }
    }

    @Test
    void spelledOutNamesAreNotAdded() {
        for (String unit : new String[]{"millimeter", "zentimeter", "kilogramm", "volt", "ampere", "ohm", "minuten"}) {
            assertFalse(new UnitTranslator(unit).hasUnit(), unit + " must not be known");
        }
    }
}
