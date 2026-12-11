package com.quasiris.qsf.commons.unit;

import com.quasiris.qsf.commons.util.BigDecimalUtils;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.*;
import java.util.AbstractMap.SimpleEntry;

public class UnitTranslator {

    private SimpleEntry<String, BigDecimal> baseUnit;
    private BigDecimal baseValue;

    // NEW: remember the original unit as provided by the caller
    private String originalUnit;

    public UnitTranslator(String unit, BigDecimal value) {
        if (unit != null) {
            this.originalUnit = unit; // <-- store original
            baseUnit = getUnit(unit);
        }
        if (baseUnit != null && value != null) {
            this.baseValue = value.multiply(baseUnit.getValue()).round(MathContext.DECIMAL32);
        }
    }

    public UnitTranslator(String unit, Object value) {
        this(unit, BigDecimalUtils.toBigDecimal(value));
    }

    public UnitTranslator(String unit) {
        this.originalUnit = unit; // <-- store original
        baseUnit = getUnit(unit);
    }

    /**
     * Looks up a unit. Units whose prefix depends on the case (mWh/MWh, nm/Nm, kN/kn)
     * only match their exact spelling. All other units match regardless of case.
     */
    private static SimpleEntry<String, BigDecimal> getUnit(String unit) {
        if (unit == null) {
            return null;
        }
        SimpleEntry<String, BigDecimal> exact = caseSensitiveUnitMapping.get(unit);
        if (exact != null) {
            return exact;
        }
        String lower = unit.toLowerCase(Locale.ROOT);
        if (ambiguousLowerCase.contains(lower)) {
            return null;
        }
        return unitMapping.get(lower);
    }

    public BigDecimal getBaseValue() { return baseValue; }

    public BigDecimal getValueForUnit(String unit) {
        BigDecimal normFactor = getUnit(unit).getValue();
        return baseValue.divide(normFactor, MathContext.DECIMAL32);
    }

    public String getBaseUnit() {
        if (baseUnit == null) return null;
        return baseUnit.getKey();
    }

    public boolean isBaseUnit(String unit) {
        SimpleEntry<String, BigDecimal> baseUnit = getUnit(unit);
        if (baseUnit == null) return false;
        return baseUnit.getKey().equalsIgnoreCase(unit);
    }

    public BigDecimal getNormFactor() { return baseUnit.getValue(); }

    public boolean hasUnit() { return this.baseUnit != null; }

    // ---------------- NEW: sortable string with original unit suffix ----------------

    /**
     * Returns a character-sortable string:
     * - number is converted to a canonical sortable unit (mm, g, B, s)
     * - output keeps the ORIGINAL unit label (as provided to the constructor)
     * - format: zero-padded integer part + '.' + fixed decimals + ' ' + originalUnit
     *   e.g. 55 cm -> 550.0 in mm -> "0000550.0 cm"
     *
     * @param zeroPadInteger number of digits for the integer part (zero-padded)
     * @param decimals number of fractional digits (fixed-width)
     */
    public String toSortableString(int zeroPadInteger, int decimals, String unitLabel) {
        if (!hasUnit() || baseValue == null) {
            throw new IllegalStateException("No unit/value set.");
        }

        // convert baseValue to that sortable numeric unit
        BigDecimal numeric = getValueForUnit(baseUnit.getKey());

        // round to fixed decimals
        BigDecimal scaled = numeric.setScale(decimals, RoundingMode.HALF_UP);

        // split into integer / fractional strings
        String str = scaled.toPlainString();
        String intPart, fracPart;
        int dot = str.indexOf('.');
        if (dot >= 0) {
            intPart = str.substring(0, dot);
            fracPart = str.substring(dot + 1);
        } else {
            intPart = str;
            fracPart = (decimals > 0) ? "0".repeat(decimals) : "";
        }

        // left-pad integer part (handle negatives)
        String sign = "";
        if (intPart.startsWith("-")) {
            sign = "-";
            intPart = intPart.substring(1);
        }
        String paddedInt = String.format("%0" + zeroPadInteger + "d", new java.math.BigInteger(intPart));

        // ensure fractional is exactly 'decimals' length
        if (decimals > 0) {
            if (fracPart.length() < decimals) {
                fracPart = (fracPart + "0".repeat(decimals)).substring(0, decimals);
            } else if (fracPart.length() > decimals) {
                fracPart = fracPart.substring(0, decimals);
            }
        }

        return decimals > 0
                ? sign + paddedInt + "." + fracPart + " " + unitLabel
                : sign + paddedInt + " " + unitLabel;
    }

    public static UnitTranslator fromSortableStringWithOriginalUnit(String value) {
        if(value == null) {
            return null;
        }
        String[] parts = value.trim().split(" ");
        Unit unit = new Unit(parts[0], parts[1]);
        String baseUnit = getUnit(unit.getUnit()).getKey();

        UnitTranslator unitTranslator = new UnitTranslator(baseUnit, new BigDecimal(unit.getNumber()));
        unitTranslator.originalUnit = unit.getUnit();
        return unitTranslator;
    }

    // ---------------- your existing unitMapping (unchanged) ----------------
    // case-insensitive units: keys are lower case
    private static HashMap<String, SimpleEntry<String, BigDecimal>> unitMapping = new HashMap<>();
    // case-sensitive units: only the exact spelling matches
    private static final HashMap<String, SimpleEntry<String, BigDecimal>> caseSensitiveUnitMapping = new HashMap<>();
    // lower case forms of the case-sensitive keys: never resolved case-insensitively
    private static final Set<String> ambiguousLowerCase = new HashSet<>();

    private static void putCaseSensitive(String unit, String base, BigDecimal factor) {
        caseSensitiveUnitMapping.put(unit, new SimpleEntry<>(base, factor));
        ambiguousLowerCase.add(unit.toLowerCase(Locale.ROOT));
    }

    static {
        // Keys in unitMapping are lower case and match any spelling.
        // putCaseSensitive: m (milli) / M (mega), n (nano) / N (newton) differ, only the exact
        // spelling matches; other spellings of these keys (e.g. "MWH", "mwh", "kn") are unknown.

        // ---- length (mm) ----
        putCaseSensitive("nm", "mm", new BigDecimal("0.000001"));
        // micro sign (U+00B5) and greek mu (U+03BC) are different characters
        unitMapping.put("µm", new SimpleEntry<>("mm", new BigDecimal("0.001")));
        unitMapping.put("μm", new SimpleEntry<>("mm", new BigDecimal("0.001")));
        unitMapping.put("mm", new SimpleEntry<>("mm", new BigDecimal(1)));
        unitMapping.put("cm", new SimpleEntry<>("mm", new BigDecimal(10)));
        unitMapping.put("dm", new SimpleEntry<>("mm", new BigDecimal(100)));
        unitMapping.put("m", new SimpleEntry<>("mm", new BigDecimal(1000)));
        unitMapping.put("meter", new SimpleEntry<>("mm", new BigDecimal(1000)));
        unitMapping.put("km", new SimpleEntry<>("mm", new BigDecimal(1_000_000)));
        unitMapping.put("zoll", new SimpleEntry<>("mm", new BigDecimal("25.4")));
        unitMapping.put("\"", new SimpleEntry<>("mm", new BigDecimal("25.4")));

        // ---- area (mm²) ----
        unitMapping.put("mm²", new SimpleEntry<>("mm²", new BigDecimal(1)));
        unitMapping.put("cm²", new SimpleEntry<>("mm²", new BigDecimal(100)));
        unitMapping.put("m²", new SimpleEntry<>("mm²", new BigDecimal(1_000_000)));
        unitMapping.put("qm", new SimpleEntry<>("mm²", new BigDecimal(1_000_000)));

        // ---- volume (L) ----
        unitMapping.put("ml", new SimpleEntry<>("L", new BigDecimal("0.001")));
        unitMapping.put("cm³", new SimpleEntry<>("L", new BigDecimal("0.001")));
        unitMapping.put("ccm", new SimpleEntry<>("L", new BigDecimal("0.001")));
        unitMapping.put("cl", new SimpleEntry<>("L", new BigDecimal("0.01")));
        unitMapping.put("dl", new SimpleEntry<>("L", new BigDecimal("0.1")));
        unitMapping.put("l", new SimpleEntry<>("L", new BigDecimal(1)));
        unitMapping.put("liter", new SimpleEntry<>("L", new BigDecimal(1)));
        unitMapping.put("hl", new SimpleEntry<>("L", new BigDecimal(100)));
        unitMapping.put("m³", new SimpleEntry<>("L", new BigDecimal(1000)));

        // ---- weight (mg) ----
        unitMapping.put("mg", new SimpleEntry<>("mg", new BigDecimal(1)));
        unitMapping.put("g", new SimpleEntry<>("mg", new BigDecimal(1000)));
        unitMapping.put("gramm", new SimpleEntry<>("mg", new BigDecimal(1000)));
        unitMapping.put("kg", new SimpleEntry<>("mg", new BigDecimal(1000_000)));
        unitMapping.put("kilo", new SimpleEntry<>("mg", new BigDecimal(1000_000)));
        unitMapping.put("t", new SimpleEntry<>("mg", new BigDecimal(1000_000_000)));
        unitMapping.put("tonne", new SimpleEntry<>("mg", new BigDecimal(1000_000_000)));

        // ---- time (s) ----
        putCaseSensitive("ms", "s", new BigDecimal("0.001"));
        unitMapping.put("s", new SimpleEntry<>("s", new BigDecimal(1)));
        unitMapping.put("sec", new SimpleEntry<>("s", new BigDecimal(1)));
        unitMapping.put("sek", new SimpleEntry<>("s", new BigDecimal(1)));
        unitMapping.put("min", new SimpleEntry<>("s", new BigDecimal(60)));
        unitMapping.put("min.", new SimpleEntry<>("s", new BigDecimal(60)));
        unitMapping.put("h", new SimpleEntry<>("s", new BigDecimal(3600)));
        unitMapping.put("std", new SimpleEntry<>("s", new BigDecimal(3600)));
        unitMapping.put("std.", new SimpleEntry<>("s", new BigDecimal(3600)));
        unitMapping.put("stunde", new SimpleEntry<>("s", new BigDecimal(3600)));
        unitMapping.put("stunden", new SimpleEntry<>("s", new BigDecimal(3600)));
        unitMapping.put("d", new SimpleEntry<>("s", new BigDecimal(24*3600)));
        unitMapping.put("tag", new SimpleEntry<>("s", new BigDecimal(24*3600)));
        unitMapping.put("tage", new SimpleEntry<>("s", new BigDecimal(24*3600)));
        unitMapping.put("kalendertag", new SimpleEntry<>("s", new BigDecimal(24*3600)));
        unitMapping.put("kalendertage", new SimpleEntry<>("s", new BigDecimal(24*3600)));
        unitMapping.put("werktag", new SimpleEntry<>("s", new BigDecimal(24*3600)));
        unitMapping.put("werktage", new SimpleEntry<>("s", new BigDecimal(24*3600)));
        unitMapping.put("arbeitstag", new SimpleEntry<>("s", new BigDecimal(24*3600)));
        unitMapping.put("arbeitstage", new SimpleEntry<>("s", new BigDecimal(24*3600)));
        unitMapping.put("woche", new SimpleEntry<>("s", new BigDecimal(7*24*3600)));
        unitMapping.put("wochen", new SimpleEntry<>("s", new BigDecimal(7*24*3600)));
        unitMapping.put("monat", new SimpleEntry<>("s", new BigDecimal(30*24*3600)));
        unitMapping.put("monate", new SimpleEntry<>("s", new BigDecimal(30*24*3600)));
        unitMapping.put("jahr", new SimpleEntry<>("s", new BigDecimal(365*24*3600)));
        unitMapping.put("jahre", new SimpleEntry<>("s", new BigDecimal(365*24*3600)));

        // ---- data size (B) ----
        unitMapping.put("bit", new SimpleEntry<>("B", new BigDecimal(0.125)));
        unitMapping.put("b", new SimpleEntry<>("B", new BigDecimal(1)));
        unitMapping.put("byte", new SimpleEntry<>("B", new BigDecimal(1)));
        unitMapping.put("kb", new SimpleEntry<>("B", new BigDecimal(1024)));
        unitMapping.put("mbit", new SimpleEntry<>("B", new BigDecimal(1024 * 1024 / 8)));
        unitMapping.put("mb", new SimpleEntry<>("B", new BigDecimal(1024*1024)));
        unitMapping.put("gb", new SimpleEntry<>("B", new BigDecimal(1024*1024*1024)));
        unitMapping.put("tb", new SimpleEntry<>("B", new BigDecimal(1024L*1024L*1024L*1024L)));

        // ---- data rate (bit/s) ----
        unitMapping.put("bit/s", new SimpleEntry<>("bit/s", new BigDecimal(1)));
        unitMapping.put("kbit/s", new SimpleEntry<>("bit/s", new BigDecimal(1024)));
        unitMapping.put("mbit/s", new SimpleEntry<>("bit/s", new BigDecimal(1024*1024)));
        unitMapping.put("gbit/s", new SimpleEntry<>("bit/s", new BigDecimal(1024*1024*1024)));
        unitMapping.put("tbit/s", new SimpleEntry<>("bit/s", new BigDecimal(1024L*1024L*1024L*1024L)));

        // ---- frequency (Hz) ----
        unitMapping.put("hz", new SimpleEntry<>("Hz", new BigDecimal(1)));
        unitMapping.put("khz", new SimpleEntry<>("Hz", new BigDecimal(1000)));
        unitMapping.put("mhz", new SimpleEntry<>("Hz", new BigDecimal(1000000)));
        unitMapping.put("ghz", new SimpleEntry<>("Hz", new BigDecimal(1000000000)));

        // ---- power (W) ----
        putCaseSensitive("mW", "W", new BigDecimal("0.001"));
        unitMapping.put("w", new SimpleEntry<>("W", new BigDecimal(1)));
        unitMapping.put("watt", new SimpleEntry<>("W", new BigDecimal(1)));
        unitMapping.put("kw", new SimpleEntry<>("W", new BigDecimal(1000)));
        putCaseSensitive("MW", "W", new BigDecimal(1_000_000));

        // ---- energy (Wh) ----
        putCaseSensitive("mWh", "Wh", new BigDecimal("0.001"));
        unitMapping.put("wh", new SimpleEntry<>("Wh", new BigDecimal(1)));
        unitMapping.put("kwh", new SimpleEntry<>("Wh", new BigDecimal(1000)));
        putCaseSensitive("MWh", "Wh", new BigDecimal(1_000_000));

        // ---- voltage (V) ----
        putCaseSensitive("mV", "V", new BigDecimal("0.001"));
        unitMapping.put("v", new SimpleEntry<>("V", new BigDecimal(1)));
        unitMapping.put("kv", new SimpleEntry<>("V", new BigDecimal(1000)));

        // ---- current (A) ----
        putCaseSensitive("mA", "A", new BigDecimal("0.001"));
        putCaseSensitive("A", "A", new BigDecimal(1));

        // ---- resistance (Ω) ---- keys are lower case: "Ω".toLowerCase() is "ω"
        putCaseSensitive("mΩ", "Ω", new BigDecimal("0.001"));
        unitMapping.put("ω", new SimpleEntry<>("Ω", new BigDecimal(1)));
        unitMapping.put("kω", new SimpleEntry<>("Ω", new BigDecimal(1000)));
        putCaseSensitive("MΩ", "Ω", new BigDecimal(1_000_000));

        // ---- pressure (Pa) ----
        unitMapping.put("pa", new SimpleEntry<>("Pa", new BigDecimal(1)));
        unitMapping.put("mbar", new SimpleEntry<>("Pa", new BigDecimal(100)));
        unitMapping.put("kpa", new SimpleEntry<>("Pa", new BigDecimal(1000)));
        unitMapping.put("psi", new SimpleEntry<>("Pa", new BigDecimal("6894.757")));
        unitMapping.put("bar", new SimpleEntry<>("Pa", new BigDecimal(100_000)));

        // ---- force (N) ----
        putCaseSensitive("N", "N", new BigDecimal(1));
        putCaseSensitive("kN", "N", new BigDecimal(1000));

        // ---- torque (Nm) ----
        putCaseSensitive("Nm", "Nm", new BigDecimal(1));

        // ---- speed (km/h) ----
        unitMapping.put("km/h", new SimpleEntry<>("km/h", new BigDecimal(1)));
        unitMapping.put("m/s", new SimpleEntry<>("km/h", new BigDecimal("3.6")));

        // ---- rotational speed (U/min) ----
        unitMapping.put("u/min", new SimpleEntry<>("U/min", new BigDecimal(1)));
        unitMapping.put("rpm", new SimpleEntry<>("U/min", new BigDecimal(1)));

        // ---- battery capacity (mAh) ----
        unitMapping.put("mah", new SimpleEntry<>("mAh", new BigDecimal(1)));
        unitMapping.put("ah", new SimpleEntry<>("mAh", new BigDecimal(1000)));

        // ---- currency (€, $) ----
        unitMapping.put("ct", new SimpleEntry<>("€", new BigDecimal("0.01")));
        unitMapping.put("cent", new SimpleEntry<>("€", new BigDecimal("0.01")));
        unitMapping.put("eur", new SimpleEntry<>("€", new BigDecimal(1)));
        unitMapping.put("€", new SimpleEntry<>("€", new BigDecimal(1)));
        unitMapping.put("$", new SimpleEntry<>("$", new BigDecimal(1)));

        // ---- pixel ----
        unitMapping.put("pixel", new SimpleEntry<>("pixel", new BigDecimal(1)));
        unitMapping.put("megapixel", new SimpleEntry<>("pixel", new BigDecimal(1000 * 1000)));
        unitMapping.put("mp", new SimpleEntry<>("pixel", new BigDecimal(1_000_000)));

        // ---- luminous flux (lumen) ----
        unitMapping.put("lumen", new SimpleEntry<>("lumen", new BigDecimal(1)));
        unitMapping.put("lm", new SimpleEntry<>("lumen", new BigDecimal(1)));

        // ---- quantities (factor) ----
        unitMapping.put("tsd", new SimpleEntry<>("tsd", new BigDecimal(1000)));
        unitMapping.put("tsd.", new SimpleEntry<>("tsd", new BigDecimal(1000)));
        unitMapping.put("mio", new SimpleEntry<>("mio", new BigDecimal(1000000)));
        unitMapping.put("mio.", new SimpleEntry<>("mio", new BigDecimal(1000000)));

        // ---- units without conversion ----
        unitMapping.put("stück", new SimpleEntry<>("Stk.", new BigDecimal(1)));
        unitMapping.put("stk", new SimpleEntry<>("Stk.", new BigDecimal(1)));
        unitMapping.put("stk.", new SimpleEntry<>("Stk.", new BigDecimal(1)));

        unitMapping.put("port", new SimpleEntry<>("Port", new BigDecimal(1)));
        unitMapping.put("ports", new SimpleEntry<>("Port", new BigDecimal(1)));

        unitMapping.put("seite", new SimpleEntry<>("seite", new BigDecimal(1)));
        unitMapping.put("seiten", new SimpleEntry<>("seite", new BigDecimal(1)));

        unitMapping.put("fach", new SimpleEntry<>("fach", new BigDecimal(1)));

        unitMapping.put("grad", new SimpleEntry<>("°C", new BigDecimal(1)));
        unitMapping.put("°c", new SimpleEntry<>("°C", new BigDecimal(1)));
        unitMapping.put("°", new SimpleEntry<>("°C", new BigDecimal(1)));

        unitMapping.put("bilder/s", new SimpleEntry<>("fps", new BigDecimal(1)));
        unitMapping.put("fps", new SimpleEntry<>("fps", new BigDecimal(1)));

        unitMapping.put("w/kg", new SimpleEntry<>("W/kg", new BigDecimal(1)));
        unitMapping.put("dpi", new SimpleEntry<>("dpi", new BigDecimal(1)));
        unitMapping.put("lux", new SimpleEntry<>("Lux", new BigDecimal(1)));
        unitMapping.put("db", new SimpleEntry<>("dB", new BigDecimal(1)));
        unitMapping.put("db(a)", new SimpleEntry<>("dB(A)", new BigDecimal(1)));
        unitMapping.put("dbi", new SimpleEntry<>("dbi", new BigDecimal(1)));
        unitMapping.put("dbm", new SimpleEntry<>("dBm", new BigDecimal(1)));
        unitMapping.put("%", new SimpleEntry<>("%", new BigDecimal(1)));

        unitMapping.put("none", new SimpleEntry<>("none", new BigDecimal(1)));
    }

    public String getOriginalUnit() {
        return originalUnit;
    }

    public void setOriginalUnit(String originalUnit) {
        this.originalUnit = originalUnit;
    }

    // ---------------- your existing expand() (unchanged) ----------------
    public List<String> expand() {
        List<String> expansions = new ArrayList<>();
        if (!hasUnit()) { return expansions; }
        String myBaseUnit = getBaseUnit();
        Map<String, SimpleEntry<String, BigDecimal>> allUnits = new HashMap<>(unitMapping);
        allUnits.putAll(caseSensitiveUnitMapping);
        for (Map.Entry<String, SimpleEntry<String, BigDecimal>> entry : allUnits.entrySet()) {
            String candidateUnit = entry.getKey();
            SimpleEntry<String, BigDecimal> candidateMapping = entry.getValue();
            String candidateBase = candidateMapping.getKey();
            if (myBaseUnit.equalsIgnoreCase(candidateBase)) {
                BigDecimal convertedVal = baseValue.divide(candidateMapping.getValue(), MathContext.DECIMAL32);
                BigDecimal displayVal = convertedVal.stripTrailingZeros();
                expansions.add(displayVal.toPlainString() + " " + candidateUnit);
            }
        }
        return expansions;
    }
}
