package org.nickas21.smart.data.dataEntityDto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.nickas21.smart.DefaultSmartSolarmanTuyaService;
import org.nickas21.smart.PowerValueRealTimeData;
import org.nickas21.smart.solarman.BatteryStatus;
import org.nickas21.smart.tuya.TuyaDeviceService;
import org.nickas21.smart.usr.config.PortStatus;
import org.nickas21.smart.usr.config.UsrTcpWiFiProperties;
import org.nickas21.smart.usr.data.UsrWifiBmsInverterStatus;
import org.nickas21.smart.usr.entity.UsrTcpWifiRS485_Data_GOOTO_Telemetry;
import org.nickas21.smart.usr.entity.dacha.InverterDataDacha;
import org.nickas21.smart.usr.entity.dacha.InverterDataDachaAcBatteryBlock106;
import org.nickas21.smart.usr.entity.dacha.InverterDataDachaDailyTotalBlock118;
import org.nickas21.smart.usr.entity.dacha.InverterDataDachaOutToHomeBlock8;
import org.nickas21.smart.usr.entity.golego.BatteryDataUsrTcpWiFi;
import org.nickas21.smart.usr.entity.golego.InverterDataGolego;
import org.nickas21.smart.usr.entity.golego.InverterGolegoData90;
import org.nickas21.smart.usr.entity.golego.UsrTcpWifiC0Data;
import org.nickas21.smart.usr.service.UsrTcpWiFiBatteryRegistry;
import org.nickas21.smart.usr.service.UsrTcpWiFiParseData;
import org.nickas21.smart.usr.service.UsrTcpWiFiService;
import org.nickas21.smart.util.LocationType;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static java.time.ZoneOffset.UTC;
import static org.nickas21.smart.solarman.BatteryStatus.calculateSocByVoltage;
import static org.nickas21.smart.solarman.BatteryStatus.getStatusByCurrent;
import static org.nickas21.smart.solarman.BatteryStatus.resolveCurrentByGrid;
import static org.nickas21.smart.util.StringUtils.formatTimestamp;

@Slf4j
@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class DataHomeDto {

    private static final double golegoHomePowerDefault = 42.0; // only  2 - WiFi routers
    public static final String datePatternGridStatus = "yyyy-MM-dd HH:mm";
    private static final long APP_START_TIME = System.currentTimeMillis();

    // Dacha -Update real time data: powerValueRealTimeData.getCollectionTime() * 1000
    // Golego
    // All
    long timestamp;
    // batSocNew - dacha
    double batterySoc;
    String batteryStatus;
    double batteryVol;
    double batteryCurrent;
    double batteryPower;
    String batteriesFault;

    double inverterPower;
    double solarPower;
    SolarPanelInfoDtos panelInfoDtos = null;
    double homePower;
    boolean gridStatusRealTimeOnLine;
    boolean gridStatusRealTimeSwitch;

    @JsonIgnore
    String gridStatusRelay;  // Pull-in, Break
    double gridPower;
    Map<Integer, Double> gridVoltages = new ConcurrentHashMap<>();

    double dailyConsumptionPower;
    double dailyGridPower;
    double dailyGridDayPower;
    double dailyGridNightPower;
    double dailyBatteryCharge;
    double dailyBatteryDischarge;
    double dailyProductionSolarPower;

    String timestampLastUpdateGridStatus;

    double temperatureOut;
    double humidityOut;
    double luminanceOut;
    double temperatureIn;
    double humidityIn;
    double luminanceIn;


    // Dacha
    public DataHomeDto(DefaultSmartSolarmanTuyaService solarmanTuyaService, UsrTcpWiFiParseData usrTcpWiFiParseData, TuyaDeviceService tuyaDeviceService, UsrTcpWiFiService usrTcpWiFiService) {
        Boolean gridRelayCodeDachaStateOnLine = tuyaDeviceService.getGridRelayCodeDachaStateOnLine();
        if (gridRelayCodeDachaStateOnLine != null) this.gridStatusRealTimeOnLine = gridRelayCodeDachaStateOnLine;
        Boolean gridRelayCodeDachaStateSwitch = tuyaDeviceService.getGridRelayCodeDachaStateSwitch();
        if (gridRelayCodeDachaStateSwitch != null) this.gridStatusRealTimeSwitch = gridRelayCodeDachaStateSwitch;
        var propsDascha = usrTcpWiFiService.getTcpProps();
        this.inverterPower = LocationType.DACHA.getInverterPowerDefault() * propsDascha.getPortInverterDachaCount();
        PowerValueRealTimeData powerValueRealTimeData = solarmanTuyaService.getPowerValueRealTimeData();
        if (powerValueRealTimeData != null && powerValueRealTimeData.getCollectionTime() != null) {
            this.gridStatusRelay = powerValueRealTimeData.getGridStatusRelay();
            long ts = powerValueRealTimeData.getCollectionTime() * 1000L;

            long offsetMs = updateTimeStampToUtc(ts, LocationType.DACHA.getZoneId());
            this.timestamp = ts + offsetMs;
            this.batterySoc = powerValueRealTimeData.getBatterySocValue();
            this.batteryVol = powerValueRealTimeData.getBatteryVoltageValue();
            this.batteryCurrent = calibrateCurrent(powerValueRealTimeData.getBatteryCurrentValue(), powerValueRealTimeData.getBmsCurrentValue());
            this.batteryStatus = powerValueRealTimeData.getBatteryStatusValue();
            this.solarPower = powerValueRealTimeData.getTotalProductionSolarPower();
            this.panelInfoDtos = new SolarPanelInfoDtos(powerValueRealTimeData);
            this.homePower = powerValueRealTimeData.getTotalHomePower(); // C_P_L1 + C_P_L2 + C_P_L3 (Master + Slave)

            this.dailyProductionSolarPower = powerValueRealTimeData.getDailyProductionSolarPower();
            this.dailyBatteryCharge = powerValueRealTimeData.getDailyBatteryCharge();
            this.dailyBatteryDischarge = powerValueRealTimeData.getDailyBatteryDischarge();

            this.gridPower = powerValueRealTimeData.getTotalGridInternalPower();
            this.dailyGridPower = powerValueRealTimeData.getDailyEnergyBuy();
            this.dailyConsumptionPower = this.dailyProductionSolarPower + this.dailyGridPower - this.dailyBatteryCharge + this.dailyBatteryDischarge;
            this.gridVoltages.put(1, powerValueRealTimeData.getGridVoltageL1());
            this.gridVoltages.put(2, powerValueRealTimeData.getGridVoltageL2());
            this.gridVoltages.put(3, powerValueRealTimeData.getGridVoltageL3());
            // Розрахунок фактичного споживання + втрат інверторів: (Вхід) - (Корисний вихід)
            this.batteryPower = powerValueRealTimeData.getBmsBatteryPowerValue();
        } else {
            UsrTcpWiFiProperties props = usrTcpWiFiParseData.usrTcpWiFiProperties;
            List<Integer> portsDacha = props.getAllPortsInverterDacha();
            boolean allPortsActive = portsDacha.stream()
                    .map(usrTcpWiFiService::getStatusByPort)
                    .allMatch(status -> PortStatus.ACTIVE.name().equalsIgnoreCase(status));
            InverterDataDacha inverterMasterData = null;
            if (allPortsActive)
                inverterMasterData = usrTcpWiFiParseData.usrTcpWiFiBatteryRegistry.getInverter(props.getPortInverterDacha(), InverterDataDacha.class);
            if (inverterMasterData != null && inverterMasterData.getLastTime().toEpochMilli() != inverterMasterData.getStartTime().toEpochMilli()) {
                long rawTs = inverterMasterData.getLastTime().toEpochMilli();
                long offsetMs = updateTimeStampToUtc(rawTs, LocationType.DACHA.getZoneId());
                this.timestamp = rawTs + offsetMs;
                // 1. Блок Акумулятора (BMS) — строго з Мастера (8900)
                InverterDataDachaAcBatteryBlock106 batteryBlock106 = inverterMasterData.getInverterDataDachaAcBatteryBlock106();
                if (batteryBlock106 != null) {
                    this.batterySoc = batteryBlock106.getSoc();
                    this.batteryVol = batteryBlock106.getBatteryVoltage();
                    this.batteryCurrent = batteryBlock106.getBatteryCurrent();
                    this.batteryPower = batteryBlock106.getBatteryPower();
                    this.batteryStatus = resolveBatteryStatus(this.batteryCurrent);
                }
                // 2. Блок Дому (Load) — строго з Мастера
                InverterDataDachaOutToHomeBlock8 outToHomeBlock8 = inverterMasterData.getInverterDataDachaOutToHomeBlock8();
                if (outToHomeBlock8 != null) {
                    this.homePower = outToHomeBlock8.getPowerOutTotal();
                }
                // 3. Подобові лічильники Акумулятора — строго з Мастера
                InverterDataDachaDailyTotalBlock118 dailyTotalBlock118 = inverterMasterData.getInverterDataDachaDailyTotalBlock118();
                if (dailyTotalBlock118 != null) {
                    this.dailyBatteryCharge = dailyTotalBlock118.getDailyBatteryCharge();
                    this.dailyBatteryDischarge = dailyTotalBlock118.getDailyBatteryDischarge();
                }
                // 4. --- СУМУВАННЯ СОНЦЯ З УСІХ ЛОКАЛЬНИХ ЛОГЕРІВ ---
                int totalSolarPowerSum = 0;
                double dailyProductionSolarSum = 0.0;
                for (Integer port : portsDacha) {
                    InverterDataDacha inv = usrTcpWiFiParseData.usrTcpWiFiBatteryRegistry.getInverter(port, InverterDataDacha.class);
                    if (inv != null) {
                        if (inv.getInverterDataLoadDcBlock80() != null) {
                            totalSolarPowerSum += inv.getInverterDataLoadDcBlock80().getTotalDcPowerSumPv();
                        }
                        if (inv.getInverterDataDachaDailyTotalBlock118() != null) {
                            dailyProductionSolarSum += inv.getInverterDataDachaDailyTotalBlock118().getDailyProductionSolarPower();
                        }
                    }
                }
                // Записуємо фінальні сумовані значення по сонцю
                this.solarPower = totalSolarPowerSum;
                this.dailyProductionSolarPower = dailyProductionSolarSum;
            }
        }
        // Мережа реально подається на інвертори лише коли реле OnLine І Switch увімкнено
        // gridStatusRelay; Pull-in, Break
        if (!this.isGridRelayActiveDacha()) {
            this.gridPower = 0.0;
            this.gridVoltages.put(1, 0.0);
            this.gridVoltages.put(2, 0.0);
            this.gridVoltages.put(3, 0.0);

            // Заходимо в корекцію ТІЛЬКИ якщо реальні дані вже надійшли (після старту timestamp > 0, batteryVol > 0) та ще залишився статус - charged battery
            if (this.timestamp > 0 && this.batteryVol > 0 && (this.batteryCurrent > 0 || this.batteryPower > 0)) {
                // Баланс: Сонце - Дім - Власне споживання інверторів
                double balancedBatteryPower = this.solarPower - this.homePower - this.inverterPower;

                this.batteryPower = Math.round(balancedBatteryPower * 100.0) / 100.0;
                this.batteryCurrent = Math.round((this.batteryPower / this.batteryVol) * 1000.0) / 1000.0;
                this.batteryStatus = resolveBatteryStatus(this.batteryCurrent);
            }
        }
        applyInverterPower();

        DataTemperatureDto temperatureDto = tuyaDeviceService.getTemperatureValueById(tuyaDeviceService.deviceIdTemperatureOutDacha);
        if (temperatureDto != null) {
            this.temperatureOut = temperatureDto.getTemperature();
            this.humidityOut = temperatureDto.getHumidity();
            this.luminanceOut = temperatureDto.getLuminance();
        }
        temperatureDto = tuyaDeviceService.getTemperatureValueById(tuyaDeviceService.deviceIdTemperatureInDacha);
        if (temperatureDto != null) {
            this.temperatureIn = temperatureDto.getTemperature();
            this.humidityIn = temperatureDto.getHumidity();
            this.luminanceIn = temperatureDto.getLuminance();
        }

        Map.Entry<Long, Boolean> lastUpdateTimeGridStatusEntryDacha = tuyaDeviceService.getLastUpdateTimeGridStatusInfoDacha();
        this.timestampLastUpdateGridStatus = lastUpdateTimeGridStatusEntryDacha != null ? formatTimestamp(lastUpdateTimeGridStatusEntryDacha.getKey(), datePatternGridStatus) :
                formatTimestamp(APP_START_TIME, datePatternGridStatus);

        PowerValueRealTimeData realTimeData = solarmanTuyaService.getPowerValueRealTimeData();
        if (realTimeData != null && realTimeData.getCollectionTime() != null) {
            String connectionBatteryStatus = usrTcpWiFiService.calculateStatus(realTimeData.getCollectionTime() * 1000, solarmanTuyaService.getTimeoutSecUpdate());
            log.warn("Dacha inverter and battery: is -> [{}]", connectionBatteryStatus);
        }
        log.warn("DataHomeDacha  time long: [{}], time_TZ: [{}] \n - from dto: [{}]", this.timestamp, formatTimestamp(this.timestamp, datePatternGridStatus, UTC), this);
    }

    // Golego Constructor (New architecture: Grid -> Battery -> Home(Load) -> Inverter fallback)
    public DataHomeDto (UsrTcpWiFiParseData usrTcpWiFiParseData, TuyaDeviceService tuyaDeviceService, UsrTcpWiFiService usrTcpWiFiService) {
        UsrTcpWiFiProperties tcpProps = usrTcpWiFiParseData.getUsrTcpWiFiProperties();
        Integer portInverterGolego = tcpProps.getPortInverterGolego();
        Integer portBatMasterGolego = tcpProps.getPortBatMasterGolego();
        UsrTcpWiFiBatteryRegistry usrTcpWiFiBatteryRegistry = usrTcpWiFiParseData.getUsrTcpWiFiBatteryRegistry();
        InverterDataGolego inverterDataGolego = usrTcpWiFiBatteryRegistry.getInverter(portInverterGolego, InverterDataGolego.class);
        InverterGolegoData90 inverterGolegoData90 = null;
        long inverterLastMsWithTz = 0;
        if (inverterDataGolego != null) {
            inverterGolegoData90 = inverterDataGolego.getInverterGolegoData90();
            inverterLastMsWithTz = inverterDataGolego.getLastTime() != null ? inverterDataGolego.getLastTime().toEpochMilli() : 0; // Вже з TZ getLastTime()
            log.debug("GolegoNewTCP Inverter: entity90 {}; : entity32 {}; ", inverterGolegoData90, inverterDataGolego.getInverterGolegoData32());
        }

        // =========================================================================
        // 2. BATTERY (Збір даних з активних BMS та перевірка свіжості)
        // =========================================================================
        List<Integer> batteriesActive = new ArrayList<>();
        double batteryCurrentAll = 0;
        double batterySocAll = 0;
        double batterySocBat;
        String batteryStatusBat = "";
        double batteryVolBat = 0;
        double batteryCurrentBat;
        long timestampBat = 0;
        for (Integer port : tcpProps.getAllPortsBatGolego()) {
            BatteryDataUsrTcpWiFi batteryData = usrTcpWiFiParseData.getBattery(port);
            if (batteryData == null) continue;
            UsrTcpWifiC0Data c0Data = batteryData.getC0Data();
            UsrTcpWifiRS485_Data_GOOTO_Telemetry dataGOOTOTelemetry = batteryData.getRs485_Data_GOOTO_Telemetry();

            if (PortStatus.ACTIVE.name().equals(usrTcpWiFiService.getStatusByPort(port))) {
                if (c0Data != null && c0Data.getTimestamp() != null && c0Data.getSocPercent() > 0) {
                    batterySocAll += c0Data.getSocPercent();
                    batteryCurrentAll += c0Data.getCurrentCurA();
                    if (portBatMasterGolego.equals(port)) {
                        batteryVolBat = c0Data.getVoltageCurV();
                        batteryStatusBat = c0Data.getBmsStatusStr();
                    } else if (batteryVolBat == 0) {
                        batteryVolBat = c0Data.getVoltageCurV();
                    }
                    batteryStatusBat = batteryStatusBat == null ? c0Data.getBmsStatusStr() : batteryStatusBat;
                    long offsetMs = updateTimeStampToUtc(c0Data.getTimestamp().toEpochMilli(), LocationType.GOLEGO.getZoneId());
                    timestampBat = c0Data.getTimestamp().toEpochMilli() + offsetMs;
                    batteriesActive.add(port);
                } else if (dataGOOTOTelemetry != null && dataGOOTOTelemetry.getTimestamp() != null && dataGOOTOTelemetry.getSocPercent() > 0) {
                    batterySocAll += dataGOOTOTelemetry.getSocPercent();
                    batteryCurrentAll += dataGOOTOTelemetry.getCurrentCurA();
                    if (portBatMasterGolego.equals(port)) {
                        batteryVolBat = dataGOOTOTelemetry.getVoltageCurV();
                        batteryStatusBat = dataGOOTOTelemetry.getBmsStatusStr();
                    } else if (batteryVolBat == 0) {
                        batteryVolBat = dataGOOTOTelemetry.getVoltageCurV();
                    }
                    batteryStatusBat = batteryStatusBat.isEmpty() ? dataGOOTOTelemetry.getBmsStatusStr() : batteryStatusBat;

                    long offsetMs = updateTimeStampToUtc(dataGOOTOTelemetry.getTimestamp().toEpochMilli(), LocationType.GOLEGO.getZoneId());
                    timestampBat = dataGOOTOTelemetry.getTimestamp().toEpochMilli() + offsetMs;
                    batteriesActive.add(port);
                }
            }
        }

        int batteriesActiveCnt = batteriesActive.size();
        batterySocBat = batteriesActiveCnt == 0 ? 0 : batterySocAll / batteriesActiveCnt;
        batteryCurrentBat = Math.round(batteryCurrentAll * 100.0) / 100.0;

        List<Integer> batteriesNoActive = tcpProps.getAllPortsBatGolego().stream()
                .filter(port -> !batteriesActive.contains(port))
                .toList();
        log.warn("GolegoNewTCP battery: BatteriesActivCnt [{}] BatteriesNoActive {}", batteriesActiveCnt, !batteriesNoActive.isEmpty() ? batteriesNoActive : 0);

        // =========================================================================
        // 3. INVERTER FALLBACK
        // =========================================================================
        double batterySocInv;
        String batteryStatusInv = "";
        double batteryVolInv = 0;
        double batteryCurrentInv = 0;
        double homePowerInv = 0;
        double gridVoltInv = 0;

        if (inverterGolegoData90 != null) {
            batteryVolInv = inverterGolegoData90.getBatteryVoltage() != null ? inverterGolegoData90.getBatteryVoltage() : 0.0;
            if (batteryVolInv > 0) {
                batterySocInv = Math.round(calculateSocByVoltage(batteryVolInv) * 100.0) / 100.0;
            } else {
                batterySocInv = inverterGolegoData90.getSoc() > 0 ? inverterGolegoData90.getSoc() : 0.0;
            }
            batteryCurrentInv = inverterGolegoData90.getBatteryCurrent();
            batteryStatusInv = inverterGolegoData90.getStatus();
            if (inverterGolegoData90.getLoadOutputActivePower() != null) {
                homePowerInv = inverterGolegoData90.getLoadOutputActivePower();
            }
            if (inverterGolegoData90.getAcInputVoltage() != null) {
                gridVoltInv = inverterGolegoData90.getAcInputVoltage();
            }
            log.info("Golego inverter Data90: lastTime: [{}], homePower: [{}]. gridVoltInv [{}], batterySoc: [{}], batteryStatus: [{}], batteryVol [{}], batteryCurrent [{}]",
                    formatTimestamp(inverterLastMsWithTz, datePatternGridStatus), homePowerInv, gridVoltInv, batterySocInv, batteryStatusInv, batteryVolInv, batteryCurrentInv);
        }

        // =========================================================================
        // 4. Баланс, Вивід данних в залежності від актуальності по timestamp. Перевірка знак batteryCurrent, статусу BMS, gridPower
        // =========================================================================

        // 4.1. Спочатку зчитуємо стан реле мережі Golego
        Boolean gridRelayCodeGolegoStateOnLine = tuyaDeviceService.getGridRelayCodeGolegoStateOnLine();
        if (gridRelayCodeGolegoStateOnLine != null) this.gridStatusRealTimeOnLine = gridRelayCodeGolegoStateOnLine;
        Boolean gridRelayCodeGolegoStateSwitch =  tuyaDeviceService.getGridRelayCodeGolegoStateSwitch();
        if (gridRelayCodeGolegoStateSwitch!= null) this.gridStatusRealTimeSwitch = gridRelayCodeGolegoStateSwitch;
        Map.Entry<Long, Boolean>  lastUpdateTimeGridStatusEntryGolego =  tuyaDeviceService.getLastUpdateTimeGridStatusInfoGolego();
        this.timestampLastUpdateGridStatus = lastUpdateTimeGridStatusEntryGolego != null ? formatTimestamp(lastUpdateTimeGridStatusEntryGolego.getKey(), datePatternGridStatus) :
                formatTimestamp(APP_START_TIME, datePatternGridStatus);
        boolean isGridRelayActiveGolego = this.gridStatusRealTimeOnLine && this.gridStatusRealTimeSwitch;

        // 4.2. Баланс: якщо інвертор оновлювався не пізніше ніж 30 sec тому відносно BMS — беремо дані інвертора (синхронно з homePower)

        this.homePower = this.golegoHomePowerDefault;
        if (inverterGolegoData90 != null && Math.abs(homePowerInv) > 0.001) {
            this.homePower = homePowerInv;
        }

        if (inverterGolegoData90 != null && (timestampBat - inverterLastMsWithTz) < 30_000L) {
            this.timestamp = inverterLastMsWithTz;
            this.batteryCurrent = batteryCurrentInv;
            this.batteryVol = batteryVolInv;
            this.batteryStatus = batteryStatusInv;
        } else {
            this.timestamp = timestampBat;
            this.batteryCurrent = batteryCurrentBat;
            this.batteryVol = batteryVolBat;
            this.batteryStatus = batteryStatusBat;
        }

        // 4.2. Калібровка
        this.batterySoc = batterySocBat > 0 ? batterySocBat : 0;
        if (this.batterySoc == 0 && this.batteryVol > 0) {
            this.batterySoc = Math.round(calculateSocByVoltage(this.batteryVol) * 100.0) / 100.0;
        }
        this.batteryCurrent = resolveCurrentByGrid(this.batteryCurrent, isGridRelayActiveGolego);
        this.batteryPower =  this.batteryVol * this.batteryCurrent;

        BatteryStatus statusByCurrent = getStatusByCurrent(this.batteryCurrent);
        if (!isGridRelayActiveGolego || this.batteryStatus == null || this.batteryStatus.isBlank()
                || UsrWifiBmsInverterStatus.UNKNOWN.getStatus().equalsIgnoreCase(this.batteryStatus)) {
            this.batteryStatus = statusByCurrent.getType();
        }

        if (isGridRelayActiveGolego) {
            DataGridRelayDto dataGridRelayGolegoDto = tuyaDeviceService.getGridRelayValueGolego();
            boolean hasRelayTelemetry = dataGridRelayGolegoDto != null && dataGridRelayGolegoDto.getTimeStamp() != null;
            if (hasRelayTelemetry) {
                this.gridPower = dataGridRelayGolegoDto.getGridPower();
                if (dataGridRelayGolegoDto.getGridVoltage() > 0) {
                    gridVoltInv = dataGridRelayGolegoDto.getGridVoltage();
                }
                applyInverterPower();
            } else {
                double chargePower = 0.0;
                if (inverterGolegoData90 != null
                        && inverterGolegoData90.getBatteryChargingCurrent() != null
                        && inverterGolegoData90.getBatteryVoltage() != null) {
                    chargePower = inverterGolegoData90.getBatteryChargingCurrent() * inverterGolegoData90.getBatteryVoltage();
                } else if (this.batteryCurrent > 0 && this.batteryVol > 0) {
                    chargePower = this.batteryCurrent * this.batteryVol;
                }
                this.inverterPower = LocationType.GOLEGO.getInverterPowerDefault();
                this.gridPower = this.homePower + chargePower + this.inverterPower;
            }
        } else {
            this.gridPower = 0.0;
            gridVoltInv = 0.0;
            applyInverterPower();
        }
        this.gridVoltages.put(1, gridVoltInv);

        // =========================================================================
        // 4.3. critical connect BMS and Inverter
        // =========================================================================
        long nowTime = System.currentTimeMillis();
        long inactivityTimeout = usrTcpWiFiService.getTcpProps().getMonitorInactivityTimeOut(); // 1200000L (20 хв)

        boolean isAppWarmedUp = (nowTime - APP_START_TIME) > inactivityTimeout;

        boolean isBatStale = (timestampBat <= 0) || ((nowTime - timestampBat) > inactivityTimeout);
        boolean isInvStale = (inverterLastMsWithTz <= 0) || ((nowTime - inverterLastMsWithTz) > inactivityTimeout);

        if (isAppWarmedUp && isBatStale && isInvStale) {
            log.error("GolegoNewTCP critical: no fresh data from inverter and battery BMS");
        }

        // =========================================================================
        // 5. ТЕМПЕРАТУРА ТА ДЕФОЛТНІ ПОЛЯ
        // =========================================================================
        DataTemperatureDto temperatureDto = tuyaDeviceService.getTemperatureValueById(tuyaDeviceService.deviceIdTemperatureOutGolego);
        if (temperatureDto != null) {
            this.temperatureOut = temperatureDto.getTemperature();
            this.humidityOut = temperatureDto.getHumidity();
            this.luminanceOut = temperatureDto.getLuminance();
        }
        temperatureDto = tuyaDeviceService.getTemperatureValueById(tuyaDeviceService.deviceIdTemperatureInGolego);
        if (temperatureDto != null) {
            this.temperatureIn = temperatureDto.getTemperature();
            this.humidityIn = temperatureDto.getHumidity();
            this.luminanceIn = temperatureDto.getLuminance();
        }

        this.solarPower = 0;
        this.dailyConsumptionPower = 0;
        this.dailyGridPower = 0;
        this.dailyBatteryCharge = 0;
        this.dailyBatteryDischarge = 0;
        this.dailyProductionSolarPower = 0;

        if (this.timestamp == 0) {
            this.timestamp = System.currentTimeMillis();
            long offsetMs = updateTimeStampToUtc(this.timestamp, LocationType.GOLEGO.getZoneId());
            this.timestamp += offsetMs;
        }
        log.warn("DataHome GolegoNewTCP time long: [{}], time_TZ: [{}] \n - from dto: [{}]", this.timestamp, formatTimestamp(this.timestamp, datePatternGridStatus, UTC), this);
    }

    public static synchronized List<DataAnalyticDto> updateTimeStampToUtc(List<DataAnalyticDto> incomingLocalPoints) {
        if (incomingLocalPoints == null) return new ArrayList<>();
        for (DataAnalyticDto p : incomingLocalPoints) {
            if (p.getTimestamp() != 0) {
                long offsetMs = updateTimeStampToUtc(p.getTimestamp(), p.getLocation().getZoneId());
                p.setTimestamp(p.getTimestamp() + offsetMs);
            }
        }
        return incomingLocalPoints;
    }

    public static synchronized long updateTimeStampToUtc(long timestamp, ZoneId zoneId) {
        Instant instant = Instant.ofEpochMilli(timestamp);
        ZonedDateTime zdt = instant.atZone(zoneId);
        return zdt.getOffset().getTotalSeconds() * 1000L;
    }

    public static double calibrateCurrent(double sensorValue, double directionSource) {
        double absoluteValue = Math.abs(sensorValue);
        // 1. Фільтр "шуму" (мертва зона)
        // Якщо струм менше 0.1A, вважаємо, що це похибка датчика
        if (absoluteValue < 0.1) {
            return 0.0;
        }
        // 2. Визначення знака за джерелом напрямку (BMS)
        // Якщо BMS чітко показує від'ємне значення — повертаємо розряд
        if (directionSource < -0.01) {
            return -absoluteValue;
        }

        // В усіх інших випадках — заряд (позитивне значення)
        return absoluteValue;
    }

    /**
     * Визначає текстовий статус батареї на основі відкаліброваного струму.
     * Використовує існуючий enum BatteryStatus для отримання назв типів.
     */
    private String resolveBatteryStatus(double current) {
        if (current > 0.05) {
            return BatteryStatus.CHARGING_60.getType(); // "Charging"
        } else if (current < -0.05) {
            return BatteryStatus.DISCHARGING.getType(); // "Discharging"
        } else {
            return BatteryStatus.STATIC.getType();      // "Static"
        }
    }

    private void applyInverterPower() {
        double rawInverterPower = (this.gridPower + this.solarPower) - (this.batteryPower + this.homePower);
        this.inverterPower = Math.round(rawInverterPower * 100.0) / 100.0;
    }

    private boolean isGridRelayActiveDacha() {
        // Pull-in, Break
        if ("Pull-in".equals(this.gridStatusRelay)) {
            this.gridStatusRealTimeOnLine = true;
            this.gridStatusRealTimeSwitch = true;
        }
        return  this.gridStatusRealTimeOnLine && this.gridStatusRealTimeSwitch;
    }
}
