package com.quasiris.qsf.commons.unit;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Units with wrong factors corrected for QSC-2629.
 */
class UnitTranslatorCorrectedUnitsTest {

    private static void assertBase(String unit, String value, String expectedBaseUnit, String expectedBaseValue) {
        UnitTranslator translator = new UnitTranslator(unit, new BigDecimal(value));
        assertEquals(expectedBaseUnit, translator.getBaseUnit(), "base unit of " + unit);
        assertEquals(0, new BigDecimal(expectedBaseValue).compareTo(translator.getBaseValue()),
                () -> value + " " + unit + " -> expected " + expectedBaseValue + " but was " + translator.getBaseValue());
    }

    @Test
    void centIsHundredthOfEuro() {
        assertBase("ct", "100", "€", "1");
        assertBase("cent", "250", "€", "2.5");
        assertBase("€", "1", "€", "1");
    }

    @Test
    void dollarIsItsOwnBaseWithFactorOne() {
        assertBase("$", "10", "$", "10");
    }

    @Test
    void megabitIsAnEighthOfAMegabyte() {
        assertBase("mbit", "1", "B", "131072");
        assertEquals(0, new UnitTranslator("mbit", new BigDecimal("8")).getBaseValue()
                .compareTo(new UnitTranslator("mb", new BigDecimal("1")).getBaseValue()));
    }

    @Test
    void ampereHourHasSameBaseAsMilliampereHour() {
        assertBase("Ah", "2", "mAh", "2000");
        assertBase("mAh", "2000", "mAh", "2000");
    }

    @Test
    void milliliterFactorIsExact() {
        assertEquals(0, new BigDecimal("0.001").compareTo(new UnitTranslator("ml").getNormFactor()));
        assertBase("ml", "330", "L", "0.33");
    }
}
