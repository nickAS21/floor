package org.nickas21.smart.data.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.nickas21.smart.data.dataEntityDto.DataAnalyticDto;
import org.nickas21.smart.data.dataEntityDto.DataHomeDto;
import org.nickas21.smart.data.dataEntityDto.DataTemperatureDto;
import org.nickas21.smart.tuya.TuyaDeviceService;
import org.nickas21.smart.usr.service.UsrTcpWiFiService;
import org.nickas21.smart.util.HttpUtil;
import org.nickas21.smart.util.LocationType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static java.time.ZoneOffset.UTC;
import static org.nickas21.smart.data.dataEntityDto.DataHomeDto.datePatternGridStatus;
import static org.nickas21.smart.data.dataEntityDto.DataHomeDto.updateTimeStampToUtc;
import static org.nickas21.smart.util.HttpUtil.dopMinutesForGridNight;
import static org.nickas21.smart.util.StringUtils.formatTimestamp;

@Slf4j
@Service
public class AnalyticService {

    @Value("${smart.analytic.dir:./analytic/}")
    private String dirAnalytic;

    @Value("${smart.analytic.golego.update-rate:300000}")
    private long updateRateMs;

    private final Map<String, List<DataAnalyticDto>> analyticCache = new HashMap<>();

    private final DataHomeService dataHomeService;
    private final TuyaDeviceService tuyaDeviceService;
    private final UsrTcpWiFiService usrTcpWiFiService;
    public static final String patternYearFile = "yyyy";
    public static final String patternMonthFile = "yyyy-MM";
    public static final String patternDayKey = "yyyy-MM-dd";
    private static final String separatorKey = "_";
    private final ObjectMapper objectMapper = new ObjectMapper();

    @PostConstruct
    public void init() {
        for (LocationType locationType : LocationType.values()) {
            LocalDate today = LocalDate.now(UTC);
            initAndUpdateCash(today, locationType);
        }
    }

    private void initAndUpdateCash(LocalDate today, LocationType locationType) {
        loadAndCache(today, locationType);
        LocalDate yesterday = today.minusDays(1);
        loadAndCache(yesterday, locationType);
    }

    private void loadAndCache(LocalDate date, LocationType locationType) {
        List<DataAnalyticDto> dtos = loadDtosForDate(date, locationType);
        List<DataAnalyticDto> synchronizedList = Collections.synchronizedList(
                dtos != null ? new ArrayList<>(dtos) : new ArrayList<>()
        );
        this.analyticCache.put(generateMapDateKey(date, locationType), synchronizedList);
    }

    private void removeFromCache(LocalDate today, LocationType locationType) {
        // Межа: вчорашній день. Все, що було ДО вчора (тобто позавчора і раніше), видаляємо.
        LocalDate beforeYesterday = today.minusDays(2);
        this.analyticCache.keySet().removeIf(key -> {
            try {
                // Витягуємо дату з ключа "2026-03-12_DACHA"
                String datePart = key.split("_")[0];
                LocalDate entryDate = LocalDate.parse(datePart);
                // Якщо дата запису РАНІШЕ за вчора (це і є -2, -3 і т.д.)
                if (entryDate.isBefore(beforeYesterday)) {
                    List<DataAnalyticDto> oldData = this.analyticCache.get(key);
                    if (oldData != null && !oldData.isEmpty()) {
                        // Зберігаємо в файл перед видаленням
                        saveToMonthlyFile(entryDate, oldData, locationType);
                    }
                    return true; // Видаляємо з кешу
                }
            } catch (Exception e) {
                // Пропускаємо, якщо формат ключа не той
            }
            return false;
        });
    }

    public AnalyticService(DataHomeService dataHomeService, TuyaDeviceService tuyaDeviceService, UsrTcpWiFiService usrTcpWiFiService) {
        this.dataHomeService = dataHomeService;
        this.tuyaDeviceService = tuyaDeviceService;
        this.usrTcpWiFiService = usrTcpWiFiService;
    }

    @Scheduled(initialDelay = 30000, fixedRateString = "${smart.analytic.update-rate:240000}")    // 4 min
    public void updateAndSaveAnalytic() {
        for (LocationType locationType : LocationType.values()) {

            LocalDate today = LocalDate.now(UTC);
            LocalDate yesterday = today.minusDays(1);
            String todayKey = generateMapDateKey(today, locationType);
            String yesterdayKey = generateMapDateKey(yesterday, locationType);
            synchronized (this.analyticCache) {
                // ПЕРЕВІРКА ПЕРЕХОДУ:
                // Вчорашні дані ще в кеші, а сьогоднішніх — ще не було.
                if (this.analyticCache.containsKey(yesterdayKey) && !this.analyticCache.containsKey(todayKey)) {
                    log.info("Day transition detected for {}. Cleaning up obsolete cache entries.", locationType);
                    removeFromCache(today, locationType);
                }
                // Оновлюємо поточні дані
                updateAnalytic(locationType);
            }
        }
    }

    public List<DataAnalyticDto> getAnalyticByDay(LocalDate date, LocationType locationType) {
        return loadDtosForDate(date, locationType);
    }

    public List<DataAnalyticDto> loadDtosForDate(LocalDate date, LocationType location) {
        String monthSuffix = date.format(DateTimeFormatter.ofPattern(patternMonthFile));
        String mapDateKey = generateMapDateKey(date, location);
        Path path = getPathFile(location, monthSuffix);

        List<DataAnalyticDto> cachedList = this.analyticCache.get(mapDateKey);
        if (cachedList != null) {
            if (!cachedList.isEmpty()) {
                DataAnalyticDto lastAnalyticDtoCash = cachedList.getLast();
                log.warn("Last from analyticCache DataAnalyticDto - [{}], timestampLong: [{}], timestampStr: [{}], soc: [{}]% ",
                        location.getNameForFile(), lastAnalyticDtoCash.getTimestamp(),
                        formatTimestamp(lastAnalyticDtoCash.getTimestamp(), datePatternGridStatus, UTC),
                        lastAnalyticDtoCash.getBmsSoc());
            }
            return cachedList;
        }

        if (Files.exists(path)) {
            try {
                String content = Files.readString(path, StandardCharsets.UTF_8);
                Map<String, List<DataAnalyticDto>> monthlyMap = objectMapper.readValue(content, new TypeReference<>() {});
                if (monthlyMap != null && monthlyMap.containsKey(mapDateKey)) {
                    List<DataAnalyticDto> dayPoints = monthlyMap.get(mapDateKey);
                    if (dayPoints != null) {
                        List<DataAnalyticDto> syncList = Collections.synchronizedList(new ArrayList<>(dayPoints));
                        this.analyticCache.put(mapDateKey, syncList);
                        if (!syncList.isEmpty()) {
                            DataAnalyticDto lastAnalyticDtoFile = syncList.getLast();
                            log.warn("Last from file DataAnalyticDto - [{}], timestampLong: [{}], timestampStr: [{}], soc: [{}]% ",
                                    location.getNameForFile(), lastAnalyticDtoFile.getTimestamp(),
                                    formatTimestamp(lastAnalyticDtoFile.getTimestamp(), datePatternGridStatus, UTC),
                                    lastAnalyticDtoFile.getBmsSoc());
                        }
                        return syncList;
                    }
                }
            } catch (IOException e) {
                log.error("Помилка читання архіву аналітики: {}", e.getMessage());
            }
        }
        return new ArrayList<>();
    }

    public List<DataAnalyticDto> loadDtosForDates(LocalDate dateStart, LocalDate dateFinish, LocationType location) {
        List<DataAnalyticDto> result = new ArrayList<>();
        LocalDate current = dateStart;
        Map<String, Map<String, List<DataAnalyticDto>>> monthlyFilesCache = new HashMap<>();

        while (!current.isAfter(dateFinish)) {
            String monthSuffix = current.format(DateTimeFormatter.ofPattern(patternMonthFile));
            String mapDateKey = generateMapDateKey(current, location);

            if (analyticCache.containsKey(mapDateKey)) {
                result.addAll(analyticCache.get(mapDateKey));
            } else {
                Map<String, List<DataAnalyticDto>> monthlyMap = monthlyFilesCache.computeIfAbsent(monthSuffix, k -> {
                    Path path = getPathFile(location, monthSuffix);
                    if (Files.exists(path)) {
                        try {
                            String content = Files.readString(path, StandardCharsets.UTF_8);
                            return objectMapper.readValue(content, new TypeReference<LinkedHashMap<String, List<DataAnalyticDto>>>() {});
                        } catch (IOException e) {
                            log.error("Error reading range file: {}", e.getMessage());
                        }
                    }
                    return new HashMap<>();
                });
                if (monthlyMap.containsKey(mapDateKey)) {
                    result.addAll(monthlyMap.get(mapDateKey));
                }
            }
            current = current.plusDays(1);
        }
        return result.stream().sorted(Comparator.comparingLong(DataAnalyticDto::getTimestamp)).collect(Collectors.toList());
    }

    public List<DataAnalyticDto> getAnalyticForMonth(LocationType location, String monthSuffix) {
        Path path = getPathFile(location, monthSuffix);
        if (!Files.exists(path)) return new ArrayList<>();
        try {
            String json = Files.readString(path, StandardCharsets.UTF_8);
            Map<String, List<DataAnalyticDto>> allMonthData = objectMapper.readValue(json,
                    new TypeReference<LinkedHashMap<String, List<DataAnalyticDto>>>() {});

            return allMonthData.values().stream()
                    .filter(dayList -> !dayList.isEmpty())
                    // БЕРЕМО ОСТАННЮ ТОЧКУ ДНЯ (це і є Daily за день)
                    .map(List::getLast)
                    .sorted(Comparator.comparingLong(DataAnalyticDto::getTimestamp))
                    .toList();
        } catch (IOException e) {
            log.error("Помилка: {}", e.getMessage());
            return new ArrayList<>();
        }
    }

    public List<DataAnalyticDto> getAnalyticForYear(int year, LocationType location) {
        List<DataAnalyticDto> yearData = new ArrayList<>();

        // Проходимо по всіх 12 місяцях (01, 02 ... 12)
        for (int month = 1; month <= 12; month++) {
            String monthSuffix = String.format("%d-%02d", year, month);
            Path path = getPathFile(location, monthSuffix);

            if (Files.exists(path)) {
                try {
                    String json = Files.readString(path, StandardCharsets.UTF_8);
                    Map<String, List<DataAnalyticDto>> allMonthData = objectMapper.readValue(json,
                            new TypeReference<LinkedHashMap<String, List<DataAnalyticDto>>>() {});

                    // Агрегуємо всі дні цього місяця в одну "точку місяця"
                    DataAnalyticDto monthSummary = aggregateMonth(allMonthData, monthSuffix);
                    yearData.add(monthSummary);

                } catch (IOException e) {
                    log.error("Помилка парсингу за місяць {}: {}", monthSuffix, e.getMessage());
                }
            }
        }
        return yearData;
    }

    private DataAnalyticDto aggregateMonth(Map<String, List<DataAnalyticDto>> allMonthData, String monthSuffix) {
        DataAnalyticDto summary = new DataAnalyticDto();
        // Встановлюємо таймстамп на початок місяця для сортування на фронті
        summary.setTimestamp(parseMonthToTimestamp(monthSuffix));

        double yearSolarDailyPower = 0;
        double yearHomeDailyPower = 0;
        double yearGridDailyDayPower = 0;
        double yearDailyNightPower = 0;
        double yearGridDailyTotalPower = 0;
        double yearDailyDischarge = 0;
        double yearDailyCharge = 0;

        for (List<DataAnalyticDto> dayPoints : allMonthData.values()) {
            if (!dayPoints.isEmpty()) {
                // Беремо останню точку дня (фінальне накопичене значення)
                DataAnalyticDto lastPointOfDay = dayPoints.getLast();

                yearSolarDailyPower += lastPointOfDay.getSolarDailyPower();
                yearHomeDailyPower += lastPointOfDay.getHomeDailyPower();
                yearGridDailyDayPower += lastPointOfDay.getGridDailyDayPower();
                yearDailyNightPower += lastPointOfDay.getGridDailyNightPower();
                yearGridDailyTotalPower += lastPointOfDay.getGridDailyTotalPower();
                yearDailyDischarge += lastPointOfDay.getBmsDailyDischarge();
                yearDailyCharge += lastPointOfDay.getBmsDailyCharge();
            }
        }

        // Записуємо суми в поля Daily (фронт їх підхопить як значення стовпчиків)
        summary.setSolarDailyPower(yearSolarDailyPower);
        summary.setHomeDailyPower(yearHomeDailyPower);
        summary.setGridDailyDayPower(yearGridDailyDayPower);
        summary.setGridDailyNightPower(yearDailyNightPower);
        summary.setGridDailyTotalPower(yearGridDailyTotalPower);
        summary.setBmsDailyDischarge(yearDailyDischarge);
        summary.setBmsDailyCharge(yearDailyCharge);
        return summary;
    }

    private long parseMonthToTimestamp(String monthSuffix) {
        try {
            // monthSuffix приходить як "2026-03"
            java.time.YearMonth yearMonth = java.time.YearMonth.parse(monthSuffix);

            // Перетворюємо в 1-ше число місяця, 00:00:00 UTC
            return yearMonth.atDay(1)
                    .atStartOfDay(UTC)
                    .toInstant()
                    .toEpochMilli();
        } catch (Exception e) {
            log.error("Помилка парсингу суфікса місяця {}: {}", monthSuffix, e.getMessage());
            return 0L;
        }
    }

    private synchronized void saveToMonthlyFile(LocalDate localDate, List<DataAnalyticDto> dtos, LocationType locationType) {
        String monthSuffix = localDate.format(DateTimeFormatter.ofPattern(patternMonthFile));
        Path path = getPathFile(locationType, monthSuffix);
        try {
            if (Files.notExists(path.getParent())) Files.createDirectories(path.getParent());

            // 1. Безпечне читання: при битому JSON копіює в .corrupt.<ts> і повертає порожню мапу
            Map<String, List<DataAnalyticDto>> monthData = readMonthlyMapSafely(path, locationType);

            // 2. Оновлення лише поточного дня
            String mapDateKey = generateMapDateKey(localDate, locationType);
            monthData.put(mapDateKey, new ArrayList<>(dtos));

            // 3. Атомарний запис через .tmp + ATOMIC_MOVE
            writeMonthlyMapAtomically(path, monthData);
        } catch (IOException e) {
            log.error("Помилка запису: ", e);
        }
    }

    private synchronized void updateAnalytic(LocationType locationType) {
        // 1. Отримуємо дані
        DataHomeDto dataHomeDto = (locationType == LocationType.DACHA)
                ? dataHomeService.getDataDacha()
                : dataHomeService.getDataGolego();

        long finalTs = dataHomeDto.getTimestamp();
        if (finalTs < 1000000000000L) return;

        // Не записуємо в аналітику стартові/пустишкові пакети без даних батареї
        if (dataHomeDto.getBatterySoc() <= 0 && dataHomeDto.getBatteryVol() <= 0) {
            log.warn("ANALYTIC SKIP: Data for {} has empty battery telemetry (SOC=0, Vol=0). Skipping cache/file save.", locationType);
            return;
        }

        // Порівнюємо напряму: поточний час системи проти finalTs (з допуском 70 хвилин на перехід DST)
        long now = Instant.now().toEpochMilli();
        long offsetMs = updateTimeStampToUtc(now, locationType.getZoneId());
        long systemTsWithOffset = now + offsetMs;

        // ПЕРЕВІРКА НА "ЗАЛИПАННЯ" (ставимо 70 хв, щоб перехід літо/зима не блокував роботу)
        long diffMs = systemTsWithOffset - finalTs;
        if (Math.abs(diffMs) > 70 * 60 * 1000) {
            log.error("ANALYTIC CRITICAL: Data for {} is STALE! System: [{}], Data: [{}], Diff: [{} min]. Force closing socket...",
                    locationType,
                    formatTimestamp(systemTsWithOffset, datePatternGridStatus, UTC),
                    formatTimestamp(finalTs, datePatternGridStatus, UTC),
                    diffMs / 60000);
            // Викликаємо твій метод через сервіс
            if (locationType == LocationType.DACHA) {
                usrTcpWiFiService.usrTcpWiFiParseData.usrTcpWiFiProperties.getAllPortsInverterDacha()
                        .forEach(usrTcpWiFiService::forceCloseSocket);
            } else {
                int portGolego = usrTcpWiFiService.usrTcpWiFiParseData.usrTcpWiFiProperties.getPortInverterGolego();
                usrTcpWiFiService.forceCloseSocket(portGolego);
            }

            return; // Обов'язково виходимо, щоб не плодити криві дані
        }

        // 2. Час суворо UTC
        ZonedDateTime zdtUtc = Instant.ofEpochMilli(finalTs).atZone(UTC);
        LocalDate utcDate = zdtUtc.toLocalDate();
        String mapDateKey = generateMapDateKey(utcDate, locationType);

        // 3. Кеш
        List<DataAnalyticDto> dayList = this.analyticCache.computeIfAbsent(mapDateKey,
                k -> Collections.synchronizedList(new ArrayList<>()));

        if (dayList.stream().anyMatch(e -> e.getTimestamp() == finalTs)) return;

        DataAnalyticDto last = dayList.isEmpty() ? null : dayList.getLast();
        DataAnalyticDto analyticDto = new DataAnalyticDto(locationType);

        // 4. Загальні поля
        analyticDto.setTimestamp(finalTs);
        analyticDto.setGridPower(dataHomeDto.getGridPower());
        analyticDto.setHomePower(dataHomeDto.getHomePower());
        analyticDto.setBmsSoc(dataHomeDto.getBatterySoc());
        analyticDto.setSolarPower(dataHomeDto.getSolarPower());
        analyticDto.setPanelInfoDtos(dataHomeDto.getPanelInfoDtos());
        analyticDto.setSolarDailyPower(dataHomeDto.getDailyProductionSolarPower());

        // 5. Розрахунок дельт та тарифів
        if (locationType == LocationType.DACHA) {
            analyticDto.setGridDailyTotalPower(dataHomeDto.getDailyGridPower());
            calculateGridTariffs(analyticDto, last);

            analyticDto.setHomeDailyPower(dataHomeDto.getDailyConsumptionPower());
            analyticDto.setBmsDailyDischarge(dataHomeDto.getDailyBatteryDischarge());
            analyticDto.setBmsDailyCharge(dataHomeDto.getDailyBatteryCharge());

            fillTemperatureData(analyticDto, tuyaDeviceService.deviceIdTemperatureInDacha, tuyaDeviceService.deviceIdTemperatureOutDacha);
        } else {
            double deltaTime = (double) updateRateMs / 3600000.0;
            double deltaHomeKwh = (dataHomeDto.getHomePower() / 1000.0) * deltaTime;
            double deltaBmsKwh = (dataHomeDto.getBatteryVol() * dataHomeDto.getBatteryCurrent() * deltaTime) / 1000.0;

            double gridDailyTotalPowerLast = last != null ? last.getGridDailyTotalPower() : 0;
            double deltaGridKwh = Math.max(0, (dataHomeDto.getGridPower() / 1000.0) * deltaTime);
            analyticDto.setGridDailyTotalPower(gridDailyTotalPowerLast + deltaGridKwh);
            calculateGridTariffs(analyticDto, last);

            double prevHome = (last != null) ? last.getHomeDailyPower() : 0.0;
            double prevDischarge = (last != null) ? last.getBmsDailyDischarge() : 0.0;
            double prevCharge = (last != null) ? last.getBmsDailyCharge() : 0.0;

            analyticDto.setHomeDailyPower(prevHome + deltaHomeKwh);
            if (deltaBmsKwh < 0) {
                analyticDto.setBmsDailyDischarge(prevDischarge + Math.abs(deltaBmsKwh));
                analyticDto.setBmsDailyCharge(prevCharge);
            } else {
                analyticDto.setBmsDailyCharge(prevCharge + deltaBmsKwh);
                analyticDto.setBmsDailyDischarge(prevDischarge);
            }
            fillTemperatureData(analyticDto, tuyaDeviceService.deviceIdTemperatureInGolego, tuyaDeviceService.deviceIdTemperatureOutGolego);
        }

        // 6. Збереження (якщо попередня точка була нульовою "пустишкою", прибираємо її)
        if (!dayList.isEmpty() && dayList.getLast().getBmsSoc() <= 0) {
            dayList.removeLast();
        }
        dayList.add(analyticDto);
        dayList.sort(Comparator.comparingLong(DataAnalyticDto::getTimestamp));
        saveToMonthlyFile(finalTs, locationType);
    }

    // Допоміжний метод для температури, щоб не захаращувати основний
    private void fillTemperatureData(DataAnalyticDto dto, String deviceIdTemperatureIn, String deviceIdTemperatureOut) {
        DataTemperatureDto tempOut = tuyaDeviceService.getTemperatureValueById(deviceIdTemperatureOut);
        if (tempOut != null) {
            dto.setTemperatureOut(tempOut.getTemperature());
            dto.setHumidityOut(tempOut.getHumidity());
            dto.setLuminanceOut(tempOut.getLuminance());
        }
        DataTemperatureDto tempIn = tuyaDeviceService.getTemperatureValueById(deviceIdTemperatureIn);
        if (tempIn != null) {
            dto.setTemperatureIn(tempIn.getTemperature());
            dto.setHumidityIn(tempIn.getHumidity());
            dto.setLuminanceIn(tempIn.getLuminance());
        }
    }

    private synchronized void saveToMonthlyFile(long timestamp, LocationType location) {
        ZonedDateTime zdtUtc = Instant.ofEpochMilli(timestamp).atZone(UTC);
        String monthSuffix = zdtUtc.format(DateTimeFormatter.ofPattern(patternMonthFile));
        Path path = getPathFile(location, monthSuffix);

        try {
            Path parent = path.getParent();
            if (parent != null && Files.notExists(parent)) {
                Files.createDirectories(parent);
            }

            Map<String, List<DataAnalyticDto>> monthData = readMonthlyMapSafely(path, location);
            String mapDateKey = generateMapDateKey(zdtUtc.toLocalDate(), location);
            List<DataAnalyticDto> dailyCache = this.analyticCache.get(mapDateKey);

            if (dailyCache != null) {
                monthData.put(mapDateKey, new ArrayList<>(dailyCache));
                writeMonthlyMapAtomically(path, monthData);
            }
        } catch (IOException e) {
            log.error("Failed to save file for {}: {}", monthSuffix, e.getMessage(), e);
        }
    }

    public synchronized List<DataAnalyticDto> importXmlsData(String rawJson) {
        List<DataAnalyticDto> incomingPoints;
        try {
            List<DataAnalyticDto> incomingLocalPoints = objectMapper.readValue(rawJson, new TypeReference<>(){});
            if (incomingLocalPoints == null || incomingLocalPoints.isEmpty()) {
                log.error("Import aborted: incomingLocalPoints is empty");
                return new ArrayList<>();
            }

            incomingPoints = updateTimeStampToUtc(incomingLocalPoints);
            Map<String, List<DataAnalyticDto>> pointsByMonth = incomingPoints.stream()
                    .collect(Collectors.groupingBy(p ->
                            Instant.ofEpochMilli(p.getTimestamp())
                                    .atZone(UTC)
                                    .toLocalDate()
                                    .format(DateTimeFormatter.ofPattern(patternMonthFile))
                    ));
            pointsByMonth.forEach((monthSuffix, points) -> {
                LocationType loc = points.getFirst().getLocation();
                Path path = getPathFile(loc, monthSuffix);
                try {
                    // 1. Директорії
                    Path parent = path.getParent();
                    if (parent != null && Files.notExists(parent)) {
                        Files.createDirectories(parent);
                    }

                    // 2. Читання файлу
                    Map<String, List<DataAnalyticDto>> monthData = new LinkedHashMap<>();
                    if (Files.exists(path)) {
                        try (InputStream is = Files.newInputStream(path)) {
                            monthData = objectMapper.readValue(is, new TypeReference<LinkedHashMap<String, List<DataAnalyticDto>>>() {});
                        } catch (Exception e) {
                            log.error("[{}] CRITICAL READ ERROR: {}", monthSuffix, e.getMessage(), e);
                        }
                    } else {
                        log.error("[{}] File does not exist yet. Creating new map.", monthSuffix);
                    }

                    // 3. Обробка точок
                    int count = 0;
                    for (DataAnalyticDto p : points) {
                        ZonedDateTime zdt = Instant.ofEpochMilli(p.getTimestamp()).atZone(UTC);
                        String mapDateKey = generateMapDateKey(zdt.toLocalDate(), p.getLocation());

                        List<DataAnalyticDto> dayList = monthData.computeIfAbsent(mapDateKey, k -> new ArrayList<>());
                        dayList.removeIf(old -> old.getTimestamp() == p.getTimestamp());
                        dayList.add(p);

                        count++;
                        if (count % 100 == 0) log.info("[{}] Processed {}/{} points...", monthSuffix, count, points.size());
                    }
                    monthData.values().forEach(list -> {
                        list.sort(Comparator.comparingLong(DataAnalyticDto::getTimestamp));
                        DataAnalyticDto last = null;
                        for (DataAnalyticDto p : list) {
                            calculateGridTariffs(p, last);
                            last = p;
                        }
                    });
                    byte[] jsonBytes = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(monthData);
                    Files.write(path, jsonBytes, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
                    monthData.forEach((key, list) -> {
                        this.analyticCache.put(key, Collections.synchronizedList(new ArrayList<>(list)));
                    });
                } catch (Exception e) {
                    log.error("[{}] ERROR IN MONTH BLOCK: {}", monthSuffix, e.getMessage(), e);
                    throw new RuntimeException("Import failed for " + monthSuffix, e);
                }
            });
        } catch (Exception e) {
            log.error("!!! GLOBAL IMPORT ERROR !!!: {}", e.getMessage(), e);
            throw new RuntimeException("FileSystem error for ", e);
        }
        return incomingPoints;
    }

    private String generateMapDateKey(LocalDate date, LocationType location) {
        return date.toString() + separatorKey + location.name();
    }

    private Path getPathFile(LocationType location, String monthSuffix) {
        return Paths.get(dirAnalytic, location.name() + separatorKey + monthSuffix + ".json");
    }

    private void calculateGridTariffs(DataAnalyticDto current, DataAnalyticDto last) {
        double currentTotal = current.getGridDailyTotalPower();
        LocationType locationType = current.getLocation();
        boolean isNight = HttpUtil.isNightTariff(current.getTimestamp(), locationType, dopMinutesForGridNight);

        if (last == null || currentTotal < last.getGridDailyTotalPower()) {
            current.setGridDailyNightPower(isNight ? currentTotal : 0.0);
            current.setGridDailyDayPower(isNight ? 0.0 : currentTotal);
            return;
        }

        double delta = currentTotal - last.getGridDailyTotalPower();
        current.setGridDailyNightPower(isNight ? last.getGridDailyNightPower() + delta : last.getGridDailyNightPower());
        current.setGridDailyDayPower(isNight ? last.getGridDailyDayPower() : last.getGridDailyDayPower() + delta);
    }

    public DataHomeDto getEnrichedDataGolego() {
        // Спочатку отримуємо чисті дані з сенсорів
        DataHomeDto dto = dataHomeService.getDataGolego();
        // Самі ж їх тут і збагачуємо, бо ми маємо доступ до кешу
        this.enrichWithTariffs(dto, LocationType.GOLEGO);
        return dto;
    }

    public DataHomeDto getEnrichedDataDacha() {
        DataHomeDto dto = dataHomeService.getDataDacha();
        this.enrichWithTariffs(dto, LocationType.DACHA);
        return dto;
    }

    public void enrichWithTariffs(DataHomeDto dto, LocationType location) {
        String key = generateMapDateKey(LocalDate.now(UTC), location);
        List<DataAnalyticDto> dayData = this.analyticCache.get(key);
        if (dayData != null && !dayData.isEmpty()) {
            DataAnalyticDto lastPoint = dayData.getLast();
            dto.setDailyGridDayPower(lastPoint.getGridDailyDayPower());
            dto.setDailyGridNightPower(lastPoint.getGridDailyNightPower());
            dto.setDailyGridPower(lastPoint.getGridDailyTotalPower());
            dto.setDailyConsumptionPower(lastPoint.getHomeDailyPower());
            dto.setDailyBatteryCharge(lastPoint.getBmsDailyCharge());
            dto.setDailyBatteryDischarge(lastPoint.getBmsDailyDischarge());
            dto.setDailyProductionSolarPower(lastPoint.getSolarDailyPower());
        } else {
            dto.setDailyGridDayPower(0.0);
            dto.setDailyGridNightPower(0.0);
            dto.setDailyGridPower(0.0);
            dto.setDailyConsumptionPower(0.0);
            dto.setDailyBatteryCharge(0.0);
            dto.setDailyBatteryDischarge(0.0);
            dto.setDailyProductionSolarPower(0.0);
        }
    }

    private Map<String, List<DataAnalyticDto>> readMonthlyMapSafely(Path path, LocationType location) {
        Map<String, List<DataAnalyticDto>> result = new LinkedHashMap<>();
        if (!Files.exists(path)) {
            return result;
        }

        try (InputStream is = Files.newInputStream(path)) {
            Map<String, List<DataAnalyticDto>> parsed = objectMapper.readValue(
                    is, new TypeReference<LinkedHashMap<String, List<DataAnalyticDto>>>() {}
            );
            return parsed != null ? parsed : result;
        } catch (Exception e) {
            ZoneId zoneId = location != null && location.getZoneId() != null
                    ? location.getZoneId()
                    : ZoneId.systemDefault();
            String ts = DateTimeFormatter.ofPattern("dd-HH-mm")
                    .withZone(zoneId)
                    .format(Instant.now());
            Path quarantine = path.resolveSibling(path.getFileName().toString() + ".corrupt." + ts);
            try {
                Files.copy(path, quarantine, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                log.error("Corrupted analytic file for {} backed up to {}: {}", location, quarantine, e.getMessage());
            } catch (IOException copyEx) {
                log.error("Failed to backup corrupted analytic file {} for {}: {}", path, location, copyEx.getMessage());
            }
            return result;
        }
    }

    private void writeMonthlyMapAtomically(Path targetPath, Map<String, List<DataAnalyticDto>> monthData) throws IOException {
        Path parent = targetPath.getParent();
        if (parent != null && Files.notExists(parent)) {
            Files.createDirectories(parent);
        }

        Path tempFile = Files.createTempFile(
                parent != null ? parent : Paths.get("."),
                targetPath.getFileName().toString() + ".",
                ".tmp"
        );

        try {
            byte[] jsonBytes = objectMapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(monthData);
            Files.write(tempFile, jsonBytes, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING);
            try {
                Files.move(
                        tempFile,
                        targetPath,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE
                );
            } catch (java.nio.file.AtomicMoveNotSupportedException ex) {
                Files.move(tempFile, targetPath, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tempFile);
        }
    }

    public List<Path> findRawFilesForPeriod(LocationType location, String period) throws IOException {
        Path dir = Paths.get(dirAnalytic);
        if (!Files.exists(dir)) {
            return List.of();
        }

        String locPrefix = location.name() + separatorKey;
        String norm = period == null ? "" : period.trim().replace('/', '-').replace('.', '-');

        final String key;
        if (norm.matches("\\d{4}-\\d{2}-\\d{2}") || norm.matches("\\d{4}-\\d{2}")) {
            key = norm.substring(0, 7); // YYYY-MM
        } else if (norm.matches("\\d{4}")) {
            key = norm; // YYYY
        } else {
            key = norm;
        }

        try (var stream = Files.list(dir)) {
            return stream
                    .filter(Files::isRegularFile)
                    .filter(p -> {
                        String name = p.getFileName().toString();
                        if (!name.startsWith(locPrefix)) {
                            return false;
                        }
                        return key.isEmpty() || name.contains(key);
                    })
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .toList();
        }
    }

    public String buildRawZipName(LocationType location, String period) {
        return location.name() + separatorKey + period + "_raw.zip";
    }

    public byte[] createRawExportZipBytes(LocationType location, String period) throws IOException {
        List<Path> files = findRawFilesForPeriod(location, period);
        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(baos)) {
            for (Path file : files) {
                zos.putNextEntry(new java.util.zip.ZipEntry(file.getFileName().toString()));
                Files.copy(file, zos);
                zos.closeEntry();
            }
        }
        return baos.toByteArray();
    }
}
