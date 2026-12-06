package org.nickas21.smart.solarman;

import lombok.Getter;

public enum BatteryStatus {
    STATIC("Static", 98.00),
    NOT_CHARGING_DAY_MORE_70("Not Charging Golego after ALARM", 70.00),             // if more is not charging at day after Alarm Golego
    CHARGING_60("Charging", 60.00),                                                 // if more is not charging at night
    MIN_DISCHARGING_DAY_45("Min Discharging normal", 45.00),                        // if more is not charging at night
    DISCHARGING("Discharging", 40.00),                                              //  if less is charging at night and winter
    ALARM("Alarm", 25.00);                                                          //  if less is charging all

    public static final double CURRENT_DEADBAND = 0.1;

    // Граничні значення напруги (V) для 48V (16S)
    private static final double VOL_MIN_CUTOFF = 40.0;
    private static final double VOL_KNEE_LOW = 50.4;
    private static final double VOL_KNEE_HIGH = 54.0;
    private static final double VOL_MAX_FULL = 58.4;

    // Відповідні точки SOC (%)
    private static final double SOC_MIN = 0.0;
    private static final double SOC_KNEE_LOW = 14.0;
    private static final double SOC_KNEE_HIGH = 99.0;
    private static final double SOC_MAX = 100.0;

    @Getter
    private final String type;
    @Getter
    private final double soc;

    BatteryStatus(String type, double soc) {
        this.type = type;
        this.soc = soc;
    }

    public static BatteryStatus fromType(String type) {
        for (BatteryStatus to : BatteryStatus.values()) {
            if (to.type.equals(type)) {
                return to;
            }
        }
        return null;
    }

    public static BatteryStatus getStatusByCurrent(double current) {
        if (current >= CURRENT_DEADBAND) {
            return CHARGING_60;
        } else if (current <= -CURRENT_DEADBAND) {
            return DISCHARGING;
        } else {
            return STATIC;
        }
    }
    public static String getStatusTypeByCurrent(double current) {
        return getStatusByCurrent(current).getType();
    }

    public static double resolveCurrentByGrid(double rawBatCurrent, boolean isGridRelayActive) {
        double absCurrent = Math.abs(rawBatCurrent);
        if (absCurrent < CURRENT_DEADBAND) {
            return 0.0;
        }
        return isGridRelayActive ? absCurrent : -absCurrent;
    }

    /**
     * Розрахунок SOC (%) на основі напруги (V) для 48V збірки (16S).
     * @param batteryVol вхідна напруга в вольтах
     * @return State of Charge (SOC) від 0.0 до 100.0
     */
    public static double calculateSocByVoltage(Double batteryVol) {
        if (batteryVol == null || batteryVol <= VOL_MIN_CUTOFF) return SOC_MIN;
        if (batteryVol >= VOL_MAX_FULL) return SOC_MAX;

        if (batteryVol >= VOL_KNEE_HIGH) {
            return interpolate(batteryVol, VOL_KNEE_HIGH, VOL_MAX_FULL, SOC_KNEE_HIGH, SOC_MAX);
        } else if (batteryVol >= VOL_KNEE_LOW) {
            return interpolate(batteryVol, VOL_KNEE_LOW, VOL_KNEE_HIGH, SOC_KNEE_LOW, SOC_KNEE_HIGH);
        } else {
            return interpolate(batteryVol, VOL_MIN_CUTOFF, VOL_KNEE_LOW, SOC_MIN, SOC_KNEE_LOW);
        }
    }

    private static double interpolate(double v, double vMin, double vMax, double socMin, double socMax) {
        return socMin + ((socMax - socMin) / (vMax - vMin)) * (v - vMin);
    }
}