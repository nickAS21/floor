package org.nickas21.smart.util;

import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Calendar;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

import static org.nickas21.smart.tuya.constant.TuyaApi.EMPTY_HASH;

@Slf4j
public class HttpUtil {

    /**
     * Handle mode or delete or bad devices
     */
    public static final Map<String, String> devicesInHandleMode = new ConcurrentHashMap<>(Map.of(
            "bf631d733725a51234iv5r", "Golego Floor Koridor",  // handle
            "bf4a64ba5a2b2ee05bp6wx", "Golego Floor Kuhny",   // handle
            "bfa0c1041fa8ad83e1oeik", "Boiler_Dacha_WiFi"         // bad devices old
    ));
    public static final Integer tempCurrentKuhnyMin = 2;
    public static final String offOnKey = "switch";
    public static final String offOnGridRelayDachaKey = "switch_1";
    public static final String powerGridRelayGolegoKey = "cur_power";
    public static final String relayStatusGridRelayGolegoKey = "relay_status";
    public static final String voltageGridRelayGolegoKey = "cur_voltage";
    public static final String currentGridRelayGolegoKey = "cur_current";
    public static final String tempSetKey = "temp_set";
    public static final String tempCurrentKey = "temp_current";
    public static final String invProtocolVerKey = "PTCv1";
    public static final String invParallelInformationKey = "P_INF";
    public static final String invDcVoltagePV1Key = "DV1";
    public static final String invDcVoltagePV2Key = "DV2";
    public static final String invDcCurrentPV1Key = "DC1";
    public static final String invDcCurrentPV2Key = "DC2";
    public static final String invDcPowerPV1Key = "DP1";
    public static final String invDcPowerPV2Key = "DP2";
    public static final String invMAINKey = "MAIN";
    public static final String invHMIKey = "HMI";
    public static final String invTempKey = "AC_T";    // ℃
    public static final String bmsSocKey = "BMS_SOC";
    public static final String bmsTempKey = "BMST";    // ℃
    public static final String totalSolarPowerKey = "S_P_T";
    public static final String totalEnergySellKey = "E_S_TO";
    public static final String dailyEnergySellKey = "E_S_D";
    public static final String totalEnergyBuyKey = "E_B_TO";
    public static final String dailyEnergyBuyKey = "E_B_D";
    public static final String totalHomeConsumptionPowerKey = "E_Puse_t1";

    // Home (чистий дім): сума пофазних виходів навантаження
    public static final String loadPowerL1Key = "C_P_L1";   // W
    public static final String loadPowerL2Key = "C_P_L2";   // W
    public static final String loadPowerL3Key = "C_P_L3";   // W

    // Grid
    public static final String totalGridPowerKey = "PG_Pt1";
    public static final String gridRelayStatusKey = "GRID_RELAY_ST1";
    public static final String gridStatusKey = "ST_PG1";
    public static final String gridVoltageL1Key = "G_V_L1";
    public static final String gridVoltageL2Key = "G_V_L2";
    public static final String gridVoltageL3Key = "G_V_L3";
    public static final String gridInternalPowerKey = "GS_T";  // W


    // battery
    public static final String batteryStatusKey = "B_ST1";
    public static final String batteryPowerKey = "B_P1";           // W
    public static final String batteryCurrentKey = "B_C1";         // A
    public static final String batteryVoltageKey = "B_V1";         // V
    public static final String bmsVoltageKey = "BMS_B_V1";         // V
    public static final String bmsCurrentKey = "BMS_B_C1";         // V
    public static final String batterySocKey = "B_left_cap1";            // %
    public static final String dailyBatteryChargeKey = "Etdy_cg1";       // kWh
    public static final String dailyBatteryDischargeKey = "Etdy_dcg1";   // kWh
    public static final String totalProductionSolarPowerKey = "S_P_T";   // W
    public static final String homeDailyConsumptionPowerKey = "Etdy_use1";   // kWh
    public static final String productionDailySolarPowerKey = "Etdy_ge1";   // kWh

    public static final Locale locale = Locale.forLanguageTag("en-US");
    public static final ZoneId timeZoneMain =LocationType.DACHA.getZoneId();
    // Проблема: якщо реальний час: 18:40, Дача лічильник 17:27 => +1:13
    // Поправка                      00:13                     23:00
    public static final int timeLocalNightTariffStart = 23;
    // перенtсено до enum LocationType
//    public static final int hourNightTariffStartDopDacha = 0; //  New Gama300
//    public static final int minutesNightTariffStartDopDacha = 0; //  New Gama300
//    public static final int hourNightTariffStartDopGolego = 0; //  Проблема: якщо реальний час: Дача лічильник  => +1:17 Станом на 10/10/2025 => Тому включення полів в 0:30
//    public static final int minutesNightTariffStartDopGolego = 0; //  Проблема: якщо реальний час: Дача лічильник  => +1:17 Станом на 10/10/2025 => Тому включення полів в 0:30
    public static final int hourNightTariffFinish = 6;
    public static final int minutesNightTariffFinish = 50;  // Finish night tariff 6:50


    public static String toLocaleTimeString(Long milliSec) {
        return toLocaleTimeString(Instant.ofEpochMilli(milliSec));
    }

    public static String toLocaleTimeString(Instant curInst) {
        DateTimeFormatter formatter = DateTimeFormatter
                .ofPattern("HH:mm:ss") // "HH" — is 24-format (00-23)
                .withZone(timeZoneMain);
        return formatter.format(curInst);
    }

    public static String toLocaleDateString(Long milliSec) {
        return toLocaleDateString(Instant.ofEpochMilli(milliSec));
    }
    public static String toLocaleDateString(Instant curInst) {
        DateTimeFormatter formatter = DateTimeFormatter
                .ofLocalizedDate(FormatStyle.FULL)
                .withLocale(locale)
                .withZone(timeZoneMain);
        return formatter.format(curInst);
    }
    public static String toLocaleDateTimeString(Instant curInst) {
        DateTimeFormatter formatter = DateTimeFormatter
                .ofLocalizedDateTime(FormatStyle.FULL, FormatStyle.MEDIUM)
                .withLocale(locale)
                .withZone(timeZoneMain);
        return formatter.format(curInst);
    }
    public static int toLocaleDateTimeHour() {
        Instant curInst = Instant.now();
        ZonedDateTime localDateTime = curInst.atZone(ZoneId.systemDefault());
        return localDateTime.getHour();
    }

    public static int toLocaleDateTimeMinutes() {
        Instant curInst = Instant.now();
        ZonedDateTime localDateTime = curInst.atZone(ZoneId.systemDefault());
        return localDateTime.getMinute();
    }

    public static int getCurrentTotalMinutes() {
        Instant curInst = Instant.now();
        ZonedDateTime localDateTime = curInst.atZone(ZoneId.systemDefault());
        int hour = localDateTime.getHour();
        int min = localDateTime.getMinute();
        return hour * 60 + min;
    }

    public static String toLocaleDateTimeStringToTelegram(Long milliSec) {
        DateTimeFormatter formatter = DateTimeFormatter
                .ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                .withLocale(Locale.forLanguageTag("uk-UA"))
                .withZone(timeZoneMain);
        return formatter.format(Instant.ofEpochMilli(milliSec));
    }

    public static String toUsDateTimeStringToTelegram(Long milliSec) {
        DateTimeFormatter formatter = DateTimeFormatter
                .ofLocalizedDateTime(FormatStyle.SHORT, FormatStyle.SHORT)
                .withLocale(Locale.US)
                .withZone(timeZoneMain);
        return formatter.format(Instant.ofEpochMilli(milliSec));
    }

    public static String creatHttpPathWithQueries(String path, Map<String, Object> queries) {
        String pathWithQueries = path;
        if (queries != null) {
            pathWithQueries += "?" + queries.entrySet().stream().map(it -> it.getKey() + "=" + it.getValue())
                    .collect(Collectors.joining("&"));
        }
        return pathWithQueries;
    }

    @SneakyThrows
    public static String getBodyHash(String body) {
        if (StringUtils.isBlank(body)) {
            return EMPTY_HASH;
        } else {
            MessageDigest messageDigest = MessageDigest.getInstance("SHA-256");
            messageDigest.update(body.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(messageDigest.digest());
        }
    }

    public static Long[] getSunRiseSunset(double locationLat, double locationLng) {
        Long[] result = new Long[2];
        log.info("GetSunRiseSunset Calendar dateTime: [{}]", toLocaleDateTimeString(Calendar.getInstance().toInstant()));
        Calendar date = Calendar.getInstance(TimeZone.getTimeZone(timeZoneMain));
        int localOffsetHrs = ZoneId.systemDefault().getRules().getOffset(Instant.ofEpochMilli(date.getTimeInMillis())).getTotalSeconds()/60/60;

        if (date.get(Calendar.HOUR_OF_DAY) <= localOffsetHrs) {
            date.set(Calendar.HOUR_OF_DAY, localOffsetHrs);
        }
        Calendar[] calendars = ca.rmen.sunrisesunset.SunriseSunset.getSunriseSunset(date, locationLat, locationLng);
        result[0] = calendars[0].getTimeInMillis();
        result[1] = calendars[1].getTimeInMillis();
        log.info("Sunrise at: [{}]", toLocaleTimeString(result[0]));
        log.info("Sunset  at: [{}]", toLocaleTimeString(result[1]));
        return result;
    }

    public static boolean isDeviceInHandleMode(String deviceId){
        return devicesInHandleMode.get(deviceId) != null;
    }

    /**
     * curHour == (6:50 - 8:00)
     * return true
     */
    public static boolean isSwitchRelayAfterNightOff(){
        int curHour = toLocaleDateTimeHour();
        int curMinutes = toLocaleDateTimeMinutes();
        return (curHour == (hourNightTariffFinish) && curMinutes >= minutesNightTariffFinish) ||
                curHour == (hourNightTariffFinish + 1);
    }

    /**
     * if dop = 1:20 - then in one day, else if dop = 0 then two day
     */
    public static boolean isNightTariff(LocationType locationType) {
        return isNightTariff(Instant.now().toEpochMilli(), locationType);
    }

    public static boolean isNightTariff(long timestamp, LocationType locationType) {
        int dopHour = (locationType != null) ? locationType.getDopHour() : 0;
        int dopMinutes = (locationType != null) ? locationType.getDopMinutes() : 0;
        ZoneId zoneId = (locationType != null && locationType.getZoneId() != null)
                ? locationType.getZoneId()
                : ZoneId.systemDefault();

        ZonedDateTime zdt = Instant.ofEpochMilli(timestamp).atZone(zoneId);
        int currentTotalMinutes = zdt.getHour() * 60 + zdt.getMinute();

        int startTotalMinutes = (timeLocalNightTariffStart * 60) + (dopHour * 60 + dopMinutes);
        startTotalMinutes %= 1440;
        int endTotalMinutes = hourNightTariffFinish * 60 + minutesNightTariffFinish;

        if (startTotalMinutes > endTotalMinutes) { // через північ (наприклад, 23:00 -> 06:50)
            return currentTotalMinutes >= startTotalMinutes || currentTotalMinutes < endTotalMinutes;
        } else { // в межах однієї доби
            return currentTotalMinutes >= startTotalMinutes && currentTotalMinutes < endTotalMinutes;
        }
    }
}
