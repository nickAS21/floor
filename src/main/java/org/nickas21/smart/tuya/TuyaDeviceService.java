package org.nickas21.smart.tuya;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.BooleanNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.Getter;
import lombok.Setter;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.nickas21.smart.data.dataEntityDto.DataGridRelayDto;
import org.nickas21.smart.data.dataEntityDto.DataTemperatureDto;
import org.nickas21.smart.data.service.TelegramService;
import org.nickas21.smart.data.telegram.TelegramBot;
import org.nickas21.smart.solarman.Seasons;
import org.nickas21.smart.solarman.SolarmanStationsService;
import org.nickas21.smart.tuya.mq.TuyaConnectionMsg;
import org.nickas21.smart.tuya.mq.TuyaToken;
import org.nickas21.smart.tuya.tuyaEntity.Device;
import org.nickas21.smart.tuya.tuyaEntity.DeviceStatus;
import org.nickas21.smart.tuya.tuyaEntity.DeviceUpdate;
import org.nickas21.smart.tuya.tuyaEntity.Devices;
import org.nickas21.smart.usr.entity.golego.UsrTcpWiFiBmsSummary;
import org.nickas21.smart.util.HmacSHA256Util;
import org.nickas21.smart.util.JacksonUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.RequestEntity;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClient.ResponseSpec;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Timer;
import java.util.TimerTask;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

import static org.nickas21.smart.solarman.BatteryStatus.ALARM;
import static org.nickas21.smart.solarman.BatteryStatus.DISCHARGING;
import static org.nickas21.smart.solarman.BatteryStatus.MIN_DISCHARGING_DAY_45;
import static org.nickas21.smart.solarman.BatteryStatus.NOT_CHARGING_DAY_MORE_70;
import static org.nickas21.smart.tuya.constant.TuyaApi.CODE;
import static org.nickas21.smart.tuya.constant.TuyaApi.COMMANDS;
import static org.nickas21.smart.tuya.constant.TuyaApi.GET_DEVICES_ID_URL_PATH;
import static org.nickas21.smart.tuya.constant.TuyaApi.GET_DEVICE_STATUS_URL_PATH;
import static org.nickas21.smart.tuya.constant.TuyaApi.GET_TUYA_REFRESH_TOKEN_ERROR_1010;
import static org.nickas21.smart.tuya.constant.TuyaApi.GET_TUYA_REFRESH_TOKEN_URL_PATH;
import static org.nickas21.smart.tuya.constant.TuyaApi.GET_TUYA_TOKEN_URL_PATH;
import static org.nickas21.smart.tuya.constant.TuyaApi.POST_DEVICE_COMMANDS_URL_PATH;
import static org.nickas21.smart.tuya.constant.TuyaApi.TOKEN_GRANT_TYPE;
import static org.nickas21.smart.tuya.constant.TuyaApi.VALUE;
import static org.nickas21.smart.util.HttpUtil.creatHttpPathWithQueries;
import static org.nickas21.smart.util.HttpUtil.getBodyHash;
import static org.nickas21.smart.util.HttpUtil.hourNightTariffStartDopDacha;
import static org.nickas21.smart.util.HttpUtil.hourNightTariffStartDopGolego;
import static org.nickas21.smart.util.HttpUtil.isDeviceInHandleMode;
import static org.nickas21.smart.util.HttpUtil.isNightTariff;
import static org.nickas21.smart.util.HttpUtil.isSwitchRelayAfterNightOff;
import static org.nickas21.smart.util.HttpUtil.minutesNightTariffStartDopDacha;
import static org.nickas21.smart.util.HttpUtil.minutesNightTariffStartDopGolego;
import static org.nickas21.smart.util.HttpUtil.offOnGridRelayDachaKey;
import static org.nickas21.smart.util.HttpUtil.offOnKey;
import static org.nickas21.smart.util.HttpUtil.tempCurrentKey;
import static org.nickas21.smart.util.HttpUtil.tempCurrentKuhnyMin;
import static org.nickas21.smart.util.HttpUtil.tempSetKey;
import static org.nickas21.smart.util.HttpUtil.toLocaleTimeString;
import static org.nickas21.smart.util.JacksonUtil.objectToJsonNode;
import static org.nickas21.smart.util.JacksonUtil.toJsonNode;
import static org.nickas21.smart.util.JacksonUtil.toResponseEntityObjectNode;
import static org.nickas21.smart.util.JacksonUtil.treeToValue;
import static org.nickas21.smart.util.SolarmanSocUtil.SolarmanSocPercentage.PERCENTAGE_90;
import static org.nickas21.smart.util.SolarmanSocUtil.SolarmanSocPercentage.REST_FLOAT;
import static org.nickas21.smart.util.StringUtils.isBoolean;
import static org.nickas21.smart.util.StringUtils.isDecimal;

@Slf4j
@Service
@EnableConfigurationProperties({TuyaConnectionProperties.class, TuyaDeviceProperties.class})
public class TuyaDeviceService {

    public final String gridRelayDopPrefixDacha = "gridOnlineDacha";
    public final String deviceIdTemperatureInGolego = "bf328d7e1327e7c600ncnf";
    public final String deviceIdTemperatureOutGolego = "bf2eb5d509c0b86bf3akjf";
    public final String deviceIdTemperatureOutDacha = "bfa008be96bfd5052bqybl";
    public final String deviceIdTemperatureInDacha = "bf8ba5a92ae00cb510nat5";
    public final String gridRelayDopPrefixGolego = "gridOnlineGolego";
    public final String boilerRelayDopPrefixGolego = "boilerOnlineGolego";
    public static final String deviceIdTempScaleVanna = "bfe02a3417a1a4774alyab";
    public static final String deviceIdTempScaleKuhny = "bf12ddeca9ec3aeaaboax1";
    public final String deviceId3_floor = "bf4f86fd54edc80f6aegzd";
    public final String deviceIdBadRoom = "bfa270cc48a9f36de9xi6p";

    @Getter
    @Setter
    @Value("${dacha.settings.battery_critical_night_soc_charging:60}")
    private double batteryCriticalNightSocWinterDacha; //60, 50, 40;

    @Getter
    @Setter
    @Value("${golego.settings.battery_critical_night_soc_charging:95}")
    private double batteryCriticalNightSocWinterGolego; //95 - для стабільності, 60, 50, 40, 30;

    @Getter
    @Setter
    @Value("${dacha.settings.devices_change_handle_control:false}")
    private boolean devicesChangeHandleControlDacha;

    @Getter
    @Setter
    @Value("${golego.settings.devices_change_handle_control:false}")
    private boolean devicesChangeHandleControlGolego;

    @Getter
    @Setter
    @Value("${dacha.settings.heater_night_auto_on_winter:false}")
    private boolean heaterNightAutoOnDachaWinter;

    @Getter
    @Setter
    @Value("${dacha.settings.heater_grid_auto_all_day:false}")
    private boolean heaterGridOnAutoAllDayDacha;

    @Getter
    @Setter
    @Value("${golego.settings.heater_grid_auto_all_day:false}")
    private boolean heaterGridOnAutoAllDayGolego;

    @Getter
    @Setter
    private boolean isAlarmDayGolego;

    @Getter
    @Setter
    @Value("${app.logs_limit:100}")
    private int logsAppLimit;

    @Getter
    @Value("${app.test_bot_debugging:false}")
    private boolean testBotDebugging;

    private TuyaToken accessTuyaToken;
    @Getter
    private Devices devices;

    private Entry<Long, Boolean> lastUpdateTimeGridStatusInfoDacha;

    private Entry<Long, Boolean> lastUpdateTimeGridStatusInfoGolego;

    @Getter
    private final TuyaConnectionProperties connectionConfiguration;
    @Getter
    private final TuyaDeviceProperties deviceProperties;

    private String gridRelayCodeIdDacha;
    private String gridRelayCodeIdGolego;
    private String boilerRelayCodeIdGolego;
    private Entry<Long, Double> lastUpdateTimeAlarmSocDacha;
    private Entry<Long, Double> lastUpdateTimeAlarmSocGolego;
    private final Lock queueLock = new ReentrantLock();
    private final RestTemplate httpClient = new RestTemplate();
    private final WebClient authClient = WebClient.builder().build();
//    private final WebClient webClient;
    private Long timeoutSecUpdateMillis;
    private boolean batteryCriticalOrHeatNightDachaWinter = false;
    private boolean batteryCriticalOrHeatNightGolego = false;

    @Autowired
    SolarmanStationsService solarmanStationsService;
    @Autowired
    private TelegramService telegramService;

    public TuyaDeviceService(TuyaConnectionProperties connectionConfiguration, TuyaDeviceProperties deviceProperties) {
        this.connectionConfiguration = connectionConfiguration;
        this.deviceProperties = deviceProperties;
//        this.webClient = WebClient.builder()
//                .baseUrl(connectionConfiguration.getRegion().getApiUrl())
//                .filter(ExchangeFilterFunction.ofRequestProcessor(
//                        (ClientRequest request) -> Mono.just(ClientRequest.from(request)
//                                .headers(httpHeaders -> httpHeaders.setBearerAuth(getTuyaToken().getAccessToken()))
//                                .build())))
//                .build();
    }

    public void init() {
        this.devices = new Devices(null);
        if (getTuyaToken() != null) {
            sendInitRequest();
        } else {
            log.error("Init tuya error. Tuya token required, not null.");
            throw new RuntimeException("Failed to get token for TUYA");
        }
    }

    public void devicesFromUpDateStatusValue(TuyaConnectionMsg msg) throws Exception {
        String deviceId = msg.getJson().get("devId").asText();
        JsonNode deviceStatus = msg.getJson().get("status");
        JsonNode bizCode = msg.getJson().get("bizCode");
        Device device = this.devices.getDevIds().get(deviceId);
        if (device == null) {
            device = initDeviceTuya(deviceId);
            if (device == null) {
                log.warn("Device is null. Failed to create new device ... [{}]", msg);
            } else {
                log.warn("Device is not null. Successful creation of a new device with id [{}] category [{}] consumptionPower [{}]",
                        device.getId(), device.getCategory(), device.getConsumptionPower());
            }
        }
        if (device != null && deviceStatus != null) {
            String nameField = deviceStatus.get(0).get("code").asText();
            boolean updateStatus = false;
            if ((device.getValueSetMaxOn() instanceof Boolean && tempCurrentKey.equals(nameField)) ||
                    (nameField != null && nameField.contains(offOnKey))) {
                Object valueOld = device.getStatus().get(nameField).getValue();
                boolean valueNew = deviceStatus.get(0).get("value").asBoolean();
                if (valueOld == null || !valueOld.equals(valueNew)) {
                    DeviceStatus devStatusSwitchNew = new DeviceStatus();
                    devStatusSwitchNew.setValue(deviceStatus.get(0).get("value"));
                    device.setStatus(nameField, devStatusSwitchNew);
                    log.info("Device (update switch by value): [{}] time: -> [{}] parameter: [{}] valueOld: [{}] valueNew: [{}] ",
                            device.getName(), toLocaleTimeString(Long.parseLong(String.valueOf(deviceStatus.get(0).get("t")))),
                            nameField, valueOld, devStatusSwitchNew.getValue());
                    updateStatus = true;
                }
            }
            if (!updateStatus) {
                device.setStatus(deviceStatus);
            }
            if (device.getCategory() != null && Arrays.asList(deviceProperties.getCategoryForControlPowers()).contains(device.getCategory())) {
                DeviceStatus devStatus = device.getStatus().get(nameField);
                log.info("Device: [{}] time: -> [{}] parameter: [{}] valueOld: [{}] valueNew: [{}] ",
                        device.getName(), toLocaleTimeString(Long.parseLong(String.valueOf(deviceStatus.get(0).get("t")))),
                        nameField, devStatus.getValueOld(), devStatus.getValue());
            }
        }
        if (bizCode != null && device != null) {
            if (device.setBizCode((ObjectNode) msg.getJson())) {
                if (device.getId().equals(this.getGridRelayCodeIdDacha()) ||
                        device.getId().equals(this.getGridRelayCodeIdGolego())) {
                    this.updateGridStateOnLineToTelegram(device.getId());
                }
            }
        }
    }

    /**
     * devicesToUpDateStatusValue
     */
    public void sendPostRequestCommand(String deviceId, String code, Object value, String... deviceName) throws Exception {
        ObjectNode commandsNode = JacksonUtil.newObjectNode();
        ArrayNode arrayNode = JacksonUtil.OBJECT_MAPPER.createArrayNode();
        ObjectNode data = JacksonUtil.newObjectNode();
        JsonNode valueNode = objectToJsonNode(value);
        JsonNode codeNode = objectToJsonNode(code);
        data.set(CODE, codeNode);
        data.set(VALUE, valueNode);
        arrayNode.add(data);
        commandsNode.set(COMMANDS, arrayNode);
        String path = String.format(POST_DEVICE_COMMANDS_URL_PATH, deviceId);
        sendPostRequest(path, commandsNode, deviceName);
    }

    public boolean updateAllThermostatToMin(String msgInfo) {
        String[] filters = getDeviceProperties().getCategoryForControlPowers();
        if (this.devices == null) {
            log.error("Devices is null, Devices not Update after start.");
            return false;
        }

        queueLock.lock();
        int cntUpdate = 0;
        try {
            log.info("Start update Devices [{}].", this.devices.getDevIds().size());
            Map<Device, DeviceUpdate> queueUpdate = new ConcurrentHashMap<>();

            for (Device v : this.devices.getDevIds().values()) {
                if (isCategoryMatch(v.getCategory(), filters)) {
                    DeviceUpdate deviceUpdate = getDeviceUpdate(this.getDeviceProperties().getTempSetMin(), v);
                    if (tryPutToQueue(queueUpdate, v, deviceUpdate)) {
                        cntUpdate++;
                    }
                }
            }

            if (!queueUpdate.isEmpty()) {
                updateThermostats(queueUpdate, true);
            }

        } finally {
            queueLock.unlock();
            log.info("Finish updating Devices [{}] from [{}] after [{}]", cntUpdate, this.devices.getDevIds().size(), msgInfo);
        }
        return true;
    }

    public void updateAllThermostat(Object tempSet) {
        String[] filters = getDeviceProperties().getCategoryForControlPowers();
        if (this.devices != null) {
            Map<Device, DeviceUpdate> queueUpdate = new ConcurrentHashMap<>();
            for (Map.Entry<String, Device> entry : this.devices.getDevIds().entrySet()) {
                this.deviceUpdateCategory(entry.getValue(), filters, queueUpdate, tempSet);
            }
            queueLock.lock();
            try {
                updateThermostats(queueUpdate, false);
            } finally {
                queueLock.unlock();
            }
        } else {
            log.error("updateAllThermostat -> Devices is null, Devices not Update.");
        }
    }

    public void updateAllDevicePreDestroy() {
        if (this.devices != null) {
            updateThermostatBatteryDischargePreDestroy(getDeviceProperties().getCategoryForControlPowers());
        } else {
            log.error("updateAllDevicePreDestroy -> Devices is null, Devices not Update.");
        }
    }

    public DeviceUpdate getDeviceUpdate(Object valueNew, Device v) {
        String fieldNameValueUpdate;
        Object valueOld;
        if (valueNew instanceof Boolean) {
            fieldNameValueUpdate = gridRelayDopPrefixDacha.equals(v.getValueSetMaxOn()) ||
                    boilerRelayDopPrefixGolego.equals(v.getValueSetMaxOn()) ? offOnGridRelayDachaKey : offOnKey;
            valueOld = v.getStatusValue(fieldNameValueUpdate, false);
        } else if (v.getValueSetMaxOn() != null && v.getValueSetMaxOn() instanceof Boolean) {
            fieldNameValueUpdate = offOnKey;
            valueOld = v.getStatusValue(fieldNameValueUpdate, false);
            if (valueNew == this.getDeviceProperties().getTempSetMin()) {
                valueNew = false;
            } else {
                valueNew = v.getValueSetMaxOn();
            }
        } else {
            fieldNameValueUpdate = tempSetKey;
            if (deviceIdTempScaleVanna.equals(v.getId()) || deviceIdTempScaleKuhny.equals(v.getId())){
                valueNew = Objects.equals(valueNew, deviceProperties.getTempSetMin()) ? Integer.valueOf((Integer) valueNew * 10) : v.getValueSetMaxOn() != null ? (Integer)v.getValueSetMaxOn() * 10 : null;
                valueOld = v.getStatusValue(fieldNameValueUpdate, deviceProperties.getTempSetMin() * 10);
            } else {
                valueNew = Objects.equals(valueNew, deviceProperties.getTempSetMin()) ? valueNew : v.getValueSetMaxOn();
                valueOld = v.getStatusValue(fieldNameValueUpdate, deviceProperties.getTempSetMin());
            }

        }
        return new DeviceUpdate(fieldNameValueUpdate, valueNew, valueOld);
    }

    public void updateThermostatBatteryCharge(int deltaPower, String... filters) {
        AtomicReference<Integer> atomicDeltaPower = new AtomicReference<>(deltaPower);
        LinkedHashMap<String, Device> devicesTempSort = getDevicesTempSort(true, filters);
        Map<Device, DeviceUpdate> queueUpdate = new ConcurrentHashMap<>();
        for (Device v : devicesTempSort.values()) {
            DeviceUpdate deviceUpdate = getDeviceUpdate(v.getValueSetMaxOn(), v);
            if (atomicDeltaPower.get() - v.getConsumptionPower() > 0) {
                if (tryPutToQueue(queueUpdate, v, deviceUpdate)) {
                    log.info("Device: [{}] Add to Queue. Left power: {}W", v.getName(), atomicDeltaPower.get() - v.getConsumptionPower());
                    atomicDeltaPower.getAndUpdate(value -> value - v.getConsumptionPower());
                }
            } else {
                log.info("Device: [{}] ignored - not enough power", v.getName());
            }
        }
        queueLock.lock();
        try {
            updateThermostats(queueUpdate, false);
        } finally {
            queueLock.unlock();
        }
    }

    public void updateThermostats(Map<Device, DeviceUpdate> queueUpdate, boolean isUpdateAlways) {
        int size = queueUpdate.size();
        if (size > 0) {
            // Schedule the task to run at fixed intervals
            log.info("Start updateThermostats time size: [{}]", size);
            if (timeoutSecUpdateMillis == null) {
                this.setTimeoutSecUpdateMillis(this.solarmanStationsService.getSolarmanStation().getTimeoutSec() / 2);
            }
            int intervalMillis = (timeoutSecUpdateMillis / size) / 4 < 30000 ? (int) (timeoutSecUpdateMillis / size) / 4 : 30000;
            AtomicInteger atomicTaskCnt = new AtomicInteger(0);
            Timer timer = new Timer();
            TimerTask task = new TimerTask() {
                @Override
                public void run() {
                    queueUpdate.forEach((device, deviceUpdate) -> {
                        try {
                            if (!isDeviceInHandleMode(device.getId())) {
                                Object changeValue = deviceUpdate.getValueNew();
                                Object lastValue = device.getStatusValue(deviceUpdate.getFieldNameValueUpdate());
                                String update = "";
                                if (!changeValue.equals(lastValue) || isUpdateAlways) {
                                    sendPostRequestCommand(device.getId(), deviceUpdate.getFieldNameValueUpdate(), changeValue, device.getName());
                                    atomicTaskCnt.incrementAndGet();
                                } else {
                                    update = "Not";
                                }
                                log.info("Timer: Device: [{}] " + update + " Update. Parameter [{}] lastValue [{}] changeValue [{}] ",
                                        device.getName(), deviceUpdate.getFieldNameValueUpdate(), lastValue, changeValue);
                            }
                        } catch (Exception e) {
                            log.error("Timer: Device: [{}] Update failed. [{}], intervalMillis: [{}], timeoutSecUpdateMillis [{}], size [{}]",
                                    device.getName(), e.getMessage(), intervalMillis, timeoutSecUpdateMillis, size, e);
                        }
                    });
                    // Stop the timer when iteration is complete
                    timer.cancel();
                    log.info("Finish run timer: [{}] from [{}]", atomicTaskCnt.get(), size);
                }
            };
            timer.scheduleAtFixedRate(task, 0, intervalMillis);
        } else {
            log.info("No updates to process.");
        }
    }

    public void updateThermostatBatteryDischarge(int deltaPower, String... filters) {
        AtomicReference<Integer> atomicDeltaPower = new AtomicReference<>(deltaPower);
        // Сортування (false) — ймовірно, від найпотужніших до слабших для швидкого ефекту
        LinkedHashMap<String, Device> devicesTempSort = getDevicesTempSort(false, filters);
        Map<Device, DeviceUpdate> queueUpdate = new ConcurrentHashMap<>();

        for (Device device : devicesTempSort.values()) {
            if (atomicDeltaPower.get() >= 0) {
                break;
            }
            Object valueNew = deviceProperties.getTempSetMin();
            DeviceUpdate deviceUpdate = getDeviceUpdate(valueNew, device);
            if (tryPutToQueue(queueUpdate, device, deviceUpdate)) {
                log.info("Device: [{}] Add to Queue (Discharge). Power: [{}] + [{}] = [{}]W",
                        device.getName(), atomicDeltaPower.get(), device.getConsumptionPower(),
                        atomicDeltaPower.get() + device.getConsumptionPower());
                atomicDeltaPower.getAndUpdate(value -> value + device.getConsumptionPower());
            } else {
                log.info("Device: [{}] skipped in Discharge. Left power: {}W",
                        device.getName(), atomicDeltaPower.get());
            }
        }

        if (!queueUpdate.isEmpty()) {
            queueLock.lock();
            try {
                updateThermostats(queueUpdate, false);
            } finally {
                queueLock.unlock();
            }
        }
    }

    public void updateThermostatBatteryDischargePreDestroy(String... filters) {
        LinkedHashMap<String, Device> devicesTempSort = getDevicesTempSort(false, filters);
        Map<Device, DeviceUpdate> queueUpdate = new ConcurrentHashMap<>();

        for (Device device : devicesTempSort.values()) {
            if (isDeviceInHandleMode(device.getId())) {
                log.info("PreDestroy: Device: [{}] skipped - MANUAL mode active", device.getName());
                continue;
            }

            Object valueNew = deviceProperties.getTempSetMin();
            if (device.getValueSetMaxOn() instanceof Boolean) {
                valueNew = false;
            }
            DeviceUpdate deviceUpdate = getDeviceUpdate(valueNew, device);
            if (deviceUpdate.isUpdate()) {
                log.info("Device: [{}] Update (PreDestroy). [{}] changeValue [{}] lastValue [{}]",
                        device.getName(), deviceUpdate.getFieldNameValueUpdate(),
                        deviceUpdate.getValueNew(), deviceUpdate.getValueOld());
                queueUpdate.put(device, deviceUpdate);
            }
        }

        if (!queueUpdate.isEmpty()) {
            queueLock.lock();
            try {
                updateThermostats(queueUpdate, false);
            } finally {
                queueLock.unlock();
            }
        }
    }

    private LinkedHashMap<String, Device> getDevicesTempSort(boolean order, String... filters) {
        HashMap<String, Integer> devicesPowerNotSort = new HashMap<>();
        LinkedHashMap<String, Device> sortedMap = new LinkedHashMap<>();
        Object key = null;
        Object value = null;
        try {
            for (Map.Entry<String, Device> entry : this.devices.getDevIds().entrySet()) {
                try {
                    key = entry.getKey();
                    value = entry.getValue();
                    for (String f : filters) {
                        if (entry.getValue().getCategory().equals(f)) {
                            Object statusValue = entry.getValue().getStatusValue(tempCurrentKey, deviceProperties.getTempSetMin());
                            Integer statusValueInt = statusValue instanceof com.fasterxml.jackson.databind.node.IntNode ?
                                    ((com.fasterxml.jackson.databind.node.IntNode) statusValue).intValue() : (Integer) statusValue;
                            devicesPowerNotSort.put(entry.getKey(), statusValueInt);
                        }
                    }
                } catch (Exception innerException) {
                    log.error("getDevicesTempSort: Error processing entry: key [{}], value [{}]", key, value, innerException);
                }
            }
        } catch (Exception e) {
            log.error("getDevicesTempSort: key [{}], value [{}] ", key, value, e);
        }

        List<Map.Entry<String, Integer>> list = new ArrayList<>(devicesPowerNotSort.entrySet());
        if (order) {
            list.sort(Map.Entry.comparingByValue());
        } else {
            list.sort(Map.Entry.comparingByValue(Comparator.reverseOrder()));
        }
        for (Map.Entry<String, Integer> entry : list) {
            sortedMap.put(entry.getKey(), this.devices.getDevIds().get(entry.getKey()));
        }
        return sortedMap;
    }

    @SneakyThrows
    private TuyaToken getTuyaToken() {
        if (hasValidAccessToken()) {
            if (hasRefreshAccessToken()) {
                this.accessTuyaToken = refreshTuyaToken();
                String tokenStart = this.accessTuyaToken != null && this.accessTuyaToken.getT() != null ? toLocaleTimeString(this.accessTuyaToken.getT()) : null;
                String expireTimeFinish = this.accessTuyaToken != null && this.accessTuyaToken.getExpireTimeFinish() != null ? toLocaleTimeString(this.accessTuyaToken.getExpireTimeFinish()) : null;
                log.info("Refresh Tuya token: start [{}] expireTimeFinish [{}}]", tokenStart, expireTimeFinish);
            }
        } else {
            this.accessTuyaToken = this.createTuyaToken();
            log.info("Create Tuya token: start [{}] expireTimeFinish [{}}]", toLocaleTimeString(this.accessTuyaToken.getT()), toLocaleTimeString(this.accessTuyaToken.getExpireTimeFinish()));
        }
        return this.accessTuyaToken;
    }


    private TuyaToken createTuyaToken() throws Exception {
        Map<String, Object> queries = new HashMap<>();
        queries.put("grant_type", TOKEN_GRANT_TYPE);
        String path = creatHttpPathWithQueries(GET_TUYA_TOKEN_URL_PATH, queries);
        var createToken = createGetTuyaToken(path);
        if (Objects.isNull(createToken)) {
            log.error("Create token required, not null.");
        }
        return createToken;
    }

    private TuyaToken createGetTuyaToken(String path) throws Exception {
        RequestEntity<Object> requestEntity = createGetTuyaRequest(path, true);
        ResponseEntity<ObjectNode> responseEntity = sendRequest(requestEntity);
        if (validateResponse(responseEntity) && responseEntity.getBody() != null && responseEntity.getBody().has("result")) {
            JsonNode result = responseEntity.getBody().get("result");
            Long t = responseEntity.getBody().get("t").asLong();
            String tid = responseEntity.getBody().get("tid").asText();
            return getExpireTuyaToken(result, t, tid);
        }
        return null;
    }

    private TuyaToken getExpireTuyaToken(JsonNode result, Long t, String tid) {
        return TuyaToken.builder()
                .accessToken(result.get("access_token").asText())
                .refreshToken(result.get("refresh_token").asText())
                .uid(result.get("uid").asText())
                .tid(tid)
                .expireTime(result.get("expire_time").asLong())
                .t(t)
                .build();
    }

    private boolean validateResponse(ResponseEntity<ObjectNode> responseEntity) {
        return responseEntity != null
                && HttpStatus.OK.equals(responseEntity.getStatusCode())
                && responseEntity.getBody() != null;
    }

    private TuyaToken refreshTuyaToken() throws Exception {
        String path = String.format(GET_TUYA_REFRESH_TOKEN_URL_PATH, this.accessTuyaToken.getRefreshToken());
        String ts = String.valueOf(System.currentTimeMillis());
        String signature = sign(this.connectionConfiguration.getAk() + ts +
                stringToSign(path, getBodyHash(null), HttpMethod.GET), this.connectionConfiguration.getSk());
        ResponseSpec responseSpec = this.authClient.get()
                .uri(connectionConfiguration.getRegion().getApiUrl(),
                        uriBuilder -> uriBuilder
                                .path(path)
                                .build())
                .headers(httpHeaders -> pupulateHeaders(httpHeaders, ts, signature))
                .retrieve();
        ObjectNode responseEntityNode = responseSpec.bodyToMono(ObjectNode.class).block();
        if (responseEntityNode != null && responseEntityNode.has("success") && responseEntityNode.get("success").asBoolean()) {
            JsonNode result = responseEntityNode.get("result");
            Long t = responseEntityNode.get("t").asLong();
            String tid = responseEntityNode.get("tid").asText();
            return getExpireTuyaToken(result, t, tid);
        } else {
            if (responseEntityNode != null && responseEntityNode.get("code").asInt() == GET_TUYA_REFRESH_TOKEN_ERROR_1010) {
                log.error("{}", responseEntityNode.get("msg").asText());
                return createTuyaToken();
            }
            return null;
        }
    }

    private RequestEntity<Object> createGetTuyaRequest(String path, boolean isGetToken) {
        HttpMethod httpMethod = HttpMethod.GET;
        // TODO for delete device from Developer Platform Tuya
//        if (path.split("/").length == 5){
//            String deviceIdDel = "bf11fce4b500291373jnn2";  // old Boiler Golego: bfcab8c0ea0c698dd1smap; Kuhny:	bf6c65fa548db455c5xty8; Vanna Termostat	bf11fce4b500291373jnn2
//            httpMethod = HttpMethod.DELETE;
//            path = String.format(DEL_DEVICES_ID_URL_PATH, deviceIdDel);
//        }
        String ts = String.valueOf(System.currentTimeMillis());
        HttpHeaders httpHeaders = createHeaders(ts);
        if (!isGetToken) httpHeaders.add("access_token", getTuyaToken().getAccessToken());
        String strToSign = isGetToken ? this.connectionConfiguration.getAk() + ts + stringToSign(path, getBodyHash(null), httpMethod) :
                this.connectionConfiguration.getAk() + accessTuyaToken.getAccessToken() + ts + stringToSign(path, getBodyHash(null), httpMethod);
        String signedStr = sign(strToSign, this.connectionConfiguration.getSk());
        httpHeaders.add("sign", signedStr);
        URI uri = URI.create(this.connectionConfiguration.getRegion().getApiUrl() + path);
        return new RequestEntity<>(httpHeaders, httpMethod, uri);
    }

    private RequestEntity<Object> createRequestWithBody(String path, ObjectNode body) {
        HttpMethod httpMethod = HttpMethod.POST;
        String ts = String.valueOf(System.currentTimeMillis());
        HttpHeaders httpHeaders = createHeaders(ts);
        httpHeaders.add("access_token", getTuyaToken().getAccessToken());
        String strToSign = this.connectionConfiguration.getAk() + getTuyaToken().getAccessToken() +
                ts + stringToSign(path, getBodyHash(body.toString()), httpMethod);
        String signedStr = sign(strToSign, this.connectionConfiguration.getSk());
        httpHeaders.add("sign", signedStr);
        URI uri = URI.create(this.connectionConfiguration.getRegion().getApiUrl() + path);
        return new RequestEntity<>(body.toString(), httpHeaders, httpMethod, uri);
    }

    private HttpHeaders createHeaders(String ts) {
        HttpHeaders httpHeaders = new HttpHeaders();
        httpHeaders.add("client_id", this.connectionConfiguration.getAk());
        httpHeaders.add("t", ts);
        httpHeaders.add("sign_method", "HMAC-SHA256");
        httpHeaders.add("nonce", "");
        httpHeaders.add("Content-Type", "application/json");
        return httpHeaders;
    }

    private void pupulateHeaders(HttpHeaders headers, String ts, String signature) {
        headers.add("client_id", this.connectionConfiguration.getAk());
        headers.add("t", ts);
        headers.add("sign_method", "HMAC-SHA256");
        headers.add("nonce", "");
        headers.add("sign", signature);
        headers.setContentType(MediaType.APPLICATION_JSON);
    }

    private String stringToSign(String path, String bodyHash, HttpMethod httpMethod) {
        List<String> lines = new ArrayList<>(16);
        lines.add(httpMethod.name());
        lines.add(bodyHash);
        lines.add("");
        lines.add(path);
        return String.join("\n", lines);
    }

    @SneakyThrows
    private String sign(String content, String secret) {
        byte[] rawHmac = HmacSHA256Util.sign(content, secret.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().withUpperCase().formatHex(rawHmac);
    }

    private void sendPostRequest(String path, ObjectNode commandsNode, String... deviceName) throws Exception {
        RequestEntity<Object> requestEntity = createRequestWithBody(path, commandsNode);
        ResponseEntity<ObjectNode> responseEntity = sendRequest(requestEntity);
        if (responseEntity != null && responseEntity.getBody() != null) {
            JsonNode result = responseEntity.getBody().get("result");
            if (responseEntity.getBody().has("success")) {
                JsonNode success = responseEntity.getBody().get("success");
                if (deviceName.length > 0) {
                    log.info("Device: [{}] POST result [{}], body [{}]", deviceName[0], result.booleanValue() & success.booleanValue(), requestEntity.getBody());
                    Device device = devices.getDeviceByName(deviceName[0]);
                    if (device != null) {
                        ArrayNode commands = (ArrayNode) toJsonNode(commandsNode.get("commands").toString());
                        String nameParam = commands.get(0).get("code").asText();
                        Object valueInDeviceCur = device.getStatus() != null && nameParam != null && device.getStatus().get(nameParam) != null ?
                                device.getStatus().get(nameParam).getValue() : null;
                        Object valNumber = commands.get(0).get("value").getNodeType().name().equals("NUMBER") ? commands.get(0).get("value").asInt() :
                                commands.get(0).get("value").getNodeType().name().equals("BOOLEAN") ? commands.get(0).get("value").asBoolean() : commands.get(0).get("value");
                        if (valNumber != null && !valNumber.equals(valueInDeviceCur)) {
                            DeviceStatus statusNew = new DeviceStatus();
                            statusNew.setValue(valNumber);
                            device.setStatus(commands.get(0).get("code").asText(), statusNew);
                        }
                        DeviceStatus statusCur = device.getStatus().get(nameParam);
                        log.info("Device (sendPostRequest): [{}] time: -> [{}] parameter: [{}] valueOld: [{}] valueNew: [{}] ",
                                device.getName(), toLocaleTimeString(statusCur.getEventTime()),
                                nameParam, statusCur.getValueOld(), statusCur.getValue());
                    }
                } else {
                    log.info("POST result [{}], body [{}]", result.booleanValue() & success.booleanValue(), requestEntity.getBody());
                }
            } else {
                log.error("POST result [{}], body [{}] failed", result.booleanValue(), requestEntity.getBody());
            }
        }
    }

    private void sendInitRequest() {
        for (String deviceIdWithPower : this.connectionConfiguration.getDeviceIds()) {
            try {
                String[] devId = deviceIdWithPower.split(":");
                String deviceId = devId[0];
                Object[] devParams = new Object[2];
                devParams[0] = Integer.parseInt(devId[1]);
                if (devId.length == 3) {
                    devParams[1] = isBoolean(devId[2]);
                    devParams[1] = devParams[1] != null ? devParams[1] :
                            isDecimal(devId[2]) ? Integer.parseInt(devId[2]) : devId[2];
                } else {
                    devParams[1] = deviceProperties.getTempSetMax();
                }
                initDeviceTuya(deviceId, devParams);
            } catch (Exception e) {
                log.error("Failed init device with id [{}] [{}]", deviceIdWithPower, e.getMessage());
            }
        }
        if (devices != null) {
            log.info("Init tuya Devices successful: [{}], from [{}]", devices.getDevIds().size(), this.connectionConfiguration.getDeviceIds().length);
            devices.getDevIds().forEach((key, value) -> log.info("name: [{}] id: [{}] ", value.getName(), key));
            try {
                this.updateAllThermostatToMin("start");
            } catch (Exception e) {
                log.error("Update  Devices after start is failed. [{}]", e.getMessage());
            }
        } else {
            log.error("Init tuya Devices failed All from [{}]", this.connectionConfiguration.getDeviceIds().length);
        }
    }

    private Device initDeviceTuya(String deviceId, Object... devParams) throws Exception {
        Device device = null;
        String path = String.format(GET_DEVICES_ID_URL_PATH, deviceId);
        RequestEntity<Object> requestEntity = createGetTuyaRequest(path, false);
        ResponseEntity<ObjectNode> responseEntity = sendRequest(requestEntity);
        if (responseEntity != null && responseEntity.getBody() != null) {
            JsonNode result = responseEntity.getBody().get("result");
            device = treeToValue(result, Device.class);
            device.setStatusOnline(result);
            devices.getDevIds().put(deviceId, device);
            path = String.format(GET_DEVICE_STATUS_URL_PATH, deviceId);
            requestEntity = createGetTuyaRequest(path, false);
            responseEntity = sendRequest(requestEntity);
            if (responseEntity != null) {
                if (responseEntity.getBody() != null && responseEntity.getBody().has("result")) {
                    result = responseEntity.getBody().get("result");
                    if (deviceId.equals("bf009f00764ff75397naqk")) {
                        log.info("Status gridRelayGolego: [{}] [{}]", deviceId, result.toString());
                    } else if (deviceId.equals("bf486f484c2ec56ff9bnpq")) {
                        log.info("Status gridRelayDacha  [{}] [{}]", deviceId, result.toString());
                    }
                    devices.getDevIds().get(deviceId).setStatus(result);
                }
                if (devParams.length > 0) {
                    devices.getDevIds().get(deviceId).setConsumptionPower((Integer) devParams[0]);
                    devices.getDevIds().get(deviceId).setValueSetMaxOn(devParams[1]);
                } else if ("wk".equals(device.getCategory())) {
                    devices.getDevIds().get(deviceId).setConsumptionPower(solarmanStationsService.getSolarmanStation().getDopPowerToMax());
                }
            } else {
                log.error("Init tuya Device with Id [{}}] failed... ", deviceId);
            }
        } else {
            log.warn("Device with id [{}] is not available", deviceId);
        }
        return device;
    }

    //    https://openapi.tuyaeu.com/v1.0/iot-03/devices/bfa715581477683002qb4l/freeze-state
    private ResponseEntity<ObjectNode> sendRequest(RequestEntity<Object> requestEntity) throws Exception {
        String rawBody = null;
        try {
            ResponseEntity<String> responseEntityStr =
                    httpClient.exchange(
                            requestEntity.getUrl(),
                            Objects.requireNonNull(requestEntity.getMethod()),
                            requestEntity,
                            String.class
                    );
            rawBody = responseEntityStr.getBody();

            ResponseEntity<ObjectNode> responseEntity = toResponseEntityObjectNode(responseEntityStr);
            if (!HttpStatus.OK.equals(responseEntity.getStatusCode())) {
                log.error("Non-OK status [{}] for url: [{}], rawBody: [{}]",
                        responseEntity.getStatusCode(), requestEntity.getUrl(), rawBody);
                throw new RuntimeException(String.format("No response for device command request! Reason code from Tuya Cloud: %s", responseEntity.getStatusCode()));
            } else {
                JsonNode body = toJsonNode(rawBody);
                if (body != null && body.get("success").asBoolean()) {
                    return responseEntity;
                } else {
                    log.error("Unsuccessful response from Tuya for url: [{}], rawBody: [{}]", requestEntity.getUrl(), rawBody);
                    assert responseEntity.getBody() != null;
                    if (responseEntity.getBody().has("code") && responseEntity.getBody().has("msg")) {
                        log.error("code: [{}], msg: [{}]", responseEntity.getBody().get("code").asInt(), responseEntity.getBody().get("msg").asText());
                    }
                    return null;
                }
            }
        } catch (Exception e) {
            log.error("Method: [{}], url: [{}], body: [{}], rawBody: [{}]. ",
                    requestEntity.getMethod(), requestEntity.getUrl(), requestEntity.getBody(), rawBody, e);
            String msgWithRaw = e.getMessage() + " | rawBody: " + rawBody;
            throw new Exception(msgWithRaw, e);
        }
    }

    private boolean hasValidAccessToken() {
        return this.accessTuyaToken != null && this.accessTuyaToken.getExpireTimeFinish() > System.currentTimeMillis();
    }

    private boolean hasRefreshAccessToken() {
        Long deltaRefresh = this.solarmanStationsService.getSolarmanStation().getTimeoutSec() * 1000;
        return (System.currentTimeMillis() - this.accessTuyaToken.getT()) > (this.accessTuyaToken.getExpireTimeMilli() - deltaRefresh);
    }

    public void updateGridStateOnLineToTelegram() {
        this.updateGridStateOnLineToTelegram(this.getGridRelayCodeIdDacha());
        this.updateGridStateOnLineToTelegram(this.getGridRelayCodeIdGolego());
    }

    public void updateGridStateOnLineToTelegram(String gridRelayCodeId) {
        if (!this.testBotDebugging) {
            if (this.getGridRelayCodeIdDacha() != null) {
                Entry<Long, Boolean> gridStateOnLine = this.devices.getDevIds().get(gridRelayCodeId).currentStateOnLine();
                if (gridStateOnLine != null) {
                    TelegramBot bot;
                    String msg = null;
                    Entry<Long, Boolean> lastUpdateTimeGridStatusInfo;
                    if (gridRelayCodeId.equals(this.getGridRelayCodeIdDacha())) {
                        bot = telegramService.getTelegramBotDacha();
                        lastUpdateTimeGridStatusInfo = this.lastUpdateTimeGridStatusInfoDacha;
                    } else {
                        bot = telegramService.getTelegramBotHome();
                        lastUpdateTimeGridStatusInfo = this.lastUpdateTimeGridStatusInfoGolego;
                    }
                    if (lastUpdateTimeGridStatusInfo == null) {
                        // first message
                        msg = telegramService.sendFirstMsgGridStatusToTelegram(bot, gridStateOnLine);
                    } else {
                        if (gridStateOnLine.getValue() != lastUpdateTimeGridStatusInfo.getValue()) {
                            // next  message
                            msg = telegramService.sendMsgGridStatusToTelegram(bot, lastUpdateTimeGridStatusInfo.getKey(), gridStateOnLine);
                        } else {
                            log.info("Telegram[{}] is not sending messages... because the state has not changed.", bot.getHouseName());
                        }
                    }
                    if (msg != null) {
                        if (gridRelayCodeId.equals(this.getGridRelayCodeIdDacha())) {
                            this.lastUpdateTimeGridStatusInfoDacha = gridStateOnLine;
                        } else {
                            this.lastUpdateTimeGridStatusInfoGolego = gridStateOnLine;
                        }
                        log.info("\nTelegram[{}] send msg: \n{}", bot.getHouseName(), msg);
                    }
                }
            }
        }
    }

    public void updateMessageAlarmToTelegram(String msg) {
        if (!this.testBotDebugging) {
            String message = msg == null ? "Перезавантаження програми. Початок відстеження Alarm message." : msg;  // first
            TelegramBot bot = telegramService.getTelegramBotAlarm();
            if  (bot != null) {
                telegramService.sendNotification(bot, message);
//                msg = msg == null ? "Restarting the program. Start tracking Alarm message." : msg;
                log.info("Telegram: [{}] send msg: {}", bot.getHouseName(), msg);
            } else {
                log.error("Telegram: bot [null], no send msg: {}", msg);
            }
        }
    }

    public void sendDachaGolegoBatteryChargeRemaining(double batVolNew, double batCurNew, double bmsVolNew, double bmsCurNew, double bmsTempNew, double invTempNew, double batteryChargeRemainingDacha,
                                                      double  batteryPowerNew, String batteryStatusNew, UsrTcpWiFiBmsSummary usrBmsSummary) {
        bmsCurNew = bmsCurNew == 0 ? batCurNew : bmsCurNew;

        double batteryChargeRemainingGolego = usrBmsSummary == null ? 0 : usrBmsSummary.socPercent();
        Entry<Long, Double> lastUpdateTimeAlarmDacha = new AbstractMap.SimpleEntry<>(Instant.now().toEpochMilli(), batteryChargeRemainingDacha);
        Entry<Long, Double> lastUpdateTimeAlarmGolego = usrBmsSummary == null ? null : new AbstractMap.SimpleEntry<>(usrBmsSummary.timestamp().toEpochMilli(), batteryChargeRemainingGolego);

        // If null - first
        // Not equals and (equals 100% or <= 90%)
        if (
                shouldTriggerDachaSocAlarm(this.lastUpdateTimeAlarmSocDacha, batteryChargeRemainingDacha) ||
                shouldTriggerGolegoSocAlarm(this.lastUpdateTimeAlarmSocGolego, batteryChargeRemainingGolego, usrBmsSummary)
        ) {
            String msg = "INFO, ";
            if (batteryChargeRemainingDacha <= ALARM.getSoc()) {
                msg = "ERROR, ";
            } else if (batteryChargeRemainingDacha <= DISCHARGING.getSoc()) {
                msg = "WARNING, ";
            }
            // if battery == USER
//            String msgSoc = msg + "Battery Remaining at the Country House: [" + batteryChargeRemaining + " %]/(on inverter [" + batterySocFromSolarman + " %]).";

            double bmsPower = Math.round((bmsVolNew * bmsCurNew) * 100.0) / 100.0;

            String  msgSoc = msg + "Info: Battery on the Country House:\n" +
                    "- SOC: [" + batteryChargeRemainingDacha + " %];\n" +
                    "- BatteryStatus: [" + batteryStatusNew + "];\n" +
                    "- BmsVoltage: [" + bmsVolNew + " V];\n" +
                    "- BmsPower: [" + bmsPower + " W];\n" +
                    "- BmsCurrent: [" + bmsCurNew + " A];\n" +
                    "- BmsTemperature: [" + bmsTempNew + "  ℃];\n" +
                    "- InvTemperature: [" + String.format("%.2f", invTempNew) + "  ℃];\n" +
                    "- BatteryPowers: [" + batteryPowerNew + " W];\n";
            if (usrBmsSummary == null) {
                msgSoc = msgSoc + "- BatteryVoltages: [" + String.format("%.2f", batVolNew) + " V];\n" +
                        "- BatteryCurrents: [" + batCurNew + " A].";
            } else {
                msgSoc = msgSoc + "Info: Usr Battery on Golego:\n" +
                        "- SOC: [" + usrBmsSummary.socPercent() + " %];\n"
                        + usrBmsSummary.bmsSummary();
            }
            this.updateMessageAlarmToTelegram(msgSoc);
            this.lastUpdateTimeAlarmSocDacha = lastUpdateTimeAlarmDacha;
            this.lastUpdateTimeAlarmSocGolego = lastUpdateTimeAlarmGolego;
        }
        if (usrBmsSummary != null && usrBmsSummary.bmsErrors() != null) {
            String  msgError = "Errors: Usr Battery on the Golego:\n" + usrBmsSummary.bmsErrors();
            this.updateMessageAlarmToTelegram(msgError);
        }
    }

    private boolean shouldTriggerDachaSocAlarm(Entry<Long, Double> lastValue, double newSoc) {

        // first update
        if (lastValue == null) {
            return true;
        }

        // SOC changed
        boolean changed = !lastValue.getValue().equals(newSoc);

        // SOC == 100% OR <= 90%
        boolean inRange = (newSoc == REST_FLOAT.getPercentage() ||
                newSoc <= PERCENTAGE_90.getPercentage());

        return changed && inRange;
    }

    private boolean shouldTriggerGolegoSocAlarm(Entry<Long, Double> lastValue,
                                                double newSoc,
                                                UsrTcpWiFiBmsSummary usrBmsSummary) {

        // no BMS summary → cannot check
        if (usrBmsSummary == null) {
            return false;
        }
        // first update
        if (lastValue == null) {
            return true;
        }
        // SOC changed
        boolean changed = !lastValue.getValue().equals(newSoc);
        // SOC == 100% OR <= 90%
        boolean inRange = (newSoc == REST_FLOAT.getPercentage() ||
                newSoc <= PERCENTAGE_90.getPercentage());

        return changed && inRange;
    }



    public String getGridRelayCodeIdDacha() {
        if (this.gridRelayCodeIdDacha == null) {
            this.gridRelayCodeIdDacha = this.getGridRelayCode(this.gridRelayDopPrefixDacha);
        }
        return this.gridRelayCodeIdDacha;
    }

    public DataTemperatureDto getTemperatureValueById(String deviceIdTemperature) {
        // 1. Швидка перевірка кешу
        if (this.devices != null && this.devices.getDevIds() != null) {
            Device device = this.devices.getDevIds().get(deviceIdTemperature);
            if (device != null && device.getStatus() != null) {
                return new DataTemperatureDto(device.getStatus());
            }
        }

        // 2. Якщо пристрою немає в кеші — пробуємо отримати напряму з Tuya API без 4-хвилинного зависання UI
        if (this.devices != null && hasValidAccessToken()) {
            try {
                log.info("Device {} not in cache. Fetching status from Tuya API...", deviceIdTemperature);
                Device device = initDeviceTuya(deviceIdTemperature);
                if (device != null && device.getStatus() != null) {
                    return new DataTemperatureDto(device.getStatus());
                }
            } catch (Exception e) {
                log.warn("Failed to fetch device {} on demand: {}", deviceIdTemperature, e.getMessage());
            }
        } else {
            log.debug("Device {} not in cache yet (Tuya service is still initializing).", deviceIdTemperature);
        }

        return null;
    }

    /**
     * Рекурсивний метод, який використовує системний планувальник замість Thread.sleep()
     */
//    private CompletableFuture<DataTemperatureDto> waitForDeviceData(String deviceId, int attempt) {
//        // Якщо перевищили кількість спроб (наприклад, 120 спроб по 2 сек = 4 хв)
//        if (attempt >= 120) {
//            return CompletableFuture.completedFuture(null);
//        }
//
//        // Перевіряємо наявність даних
//        if (this.devices != null && this.devices.getDevIds() != null) {
//            Device device = this.devices.getDevIds().get(deviceId);
//            if (device != null) {
//                return CompletableFuture.completedFuture(new DataTemperatureDto(device.getStatus()));
//            }
//        }
//
//        // Замість sleep — відкладаємо наступну перевірку в Executor
//        return CompletableFuture.supplyAsync(() -> null,
//                        CompletableFuture.delayedExecutor(2, TimeUnit.SECONDS))
//                .thenCompose(_ -> waitForDeviceData(deviceId, attempt + 1));
//    }

    public String getGridRelayCodeIdGolego() {
        if (this.gridRelayCodeIdGolego == null) {
            this.gridRelayCodeIdGolego = this.getGridRelayCode(this.gridRelayDopPrefixGolego);
        }
        return this.gridRelayCodeIdGolego;
    }


    public String getBoilerRelayCodeIdGolego() {
        if (this.boilerRelayCodeIdGolego == null) {
            this.boilerRelayCodeIdGolego = this.getGridRelayCode(this.boilerRelayDopPrefixGolego);
        }
        return this.boilerRelayCodeIdGolego;
    }

    public Boolean getGridRelayCodeDachaStateOnLine() {
        if (this.getGridRelayCodeIdDacha() != null) {
            Device gridDevice = this.devices.getDevIds().get(this.getGridRelayCodeIdDacha());
            if (gridDevice != null) {
                return gridDevice.getCurrentStateOnLineValue();
            }
        }
        return null;
    }

    public Boolean getGridRelayCodeGolegoStateOnLine() {
        if (this.getGridRelayCodeIdGolego() != null) {
            Device gridDevice = this.devices.getDevIds().get(this.getGridRelayCodeIdGolego());
            if (gridDevice != null) {
                return gridDevice.getCurrentStateOnLineValue();
            }
        }
        return null;
    }

    public Boolean getGridRelayCodeGolegoStateSwitch() {
        if (this.getGridRelayCodeIdGolego() != null) {
            Device gridDevice = this.devices.getDevIds().get(this.getGridRelayCodeIdGolego());
            String keySwitchGolego = offOnKey;
            if (gridDevice != null && gridDevice.getStatus() != null && gridDevice.getStatus().containsKey(keySwitchGolego)) {
                Object statusValueGolego = gridDevice.getStatus().get(keySwitchGolego).getValue();
                if (statusValueGolego instanceof Boolean){
                    return (Boolean) statusValueGolego;
                } else {
                    return ((BooleanNode)(statusValueGolego)).asBoolean();
                }
            }
        }
        return null;
    }

    public Boolean getGridRelayCodeDachaStateSwitch() {
        if (this.getGridRelayCodeIdDacha() != null) {
            Device gridDevice = this.devices.getDevIds().get(this.getGridRelayCodeIdDacha());
            String keySwitchDacha = offOnGridRelayDachaKey;
            if (gridDevice != null && gridDevice.getStatus() != null && gridDevice.getStatus().containsKey(keySwitchDacha)) {
                Object statusValueDacha = gridDevice.getStatus().get(keySwitchDacha).getValue();
                if (statusValueDacha instanceof Boolean){
                    return (Boolean) statusValueDacha;
                } else {
                    return ((BooleanNode)(statusValueDacha)).asBoolean();
                }
            }
        }
        return null;
    }

    public DataGridRelayDto getGridRelayValueGolego() {
        // 1. Швидка перевірка кешу
        String deviceIdGridRelay =this.getGridRelayCodeIdGolego();
        if (this.devices != null && this.devices.getDevIds() != null) {
            Device device = this.devices.getDevIds().get(deviceIdGridRelay);
            if (device != null && device.getStatus() != null) {
                return new DataGridRelayDto(device.getStatus());
            }
        }

        // 2. Якщо пристрою немає в кеші — пробуємо отримати напряму з Tuya API без 4-хвилинного зависання UI
        if (this.devices != null && hasValidAccessToken()) {
            try {
                log.info("Device Golego Relay {} not in cache. Fetching status from Tuya API...", deviceIdGridRelay);
                Device device = initDeviceTuya(deviceIdGridRelay);
                if (device != null && device.getStatus() != null) {
                    return new DataGridRelayDto(device.getStatus());
                }
            } catch (Exception e) {
                log.warn("Failed to fetch Device Golego Relay {} on demand: {}", deviceIdGridRelay, e.getMessage());
            }
        } else {
            log.debug("Device Golego Relay {} not in cache yet (Tuya service is still initializing).", deviceIdGridRelay);
        }
        return null;
    }

    public void setTimeoutSecUpdateMillis(Long timeoutSecUpdate) {
        this.timeoutSecUpdateMillis = timeoutSecUpdate * 1000;
    }

    /**
     * All
     * - Alarm == soc 30% Grid - on BoylerGolego - off
     * - off:  from  6:50 to 8:00
     * - on/off => handle (any) +
     * Auto
     * - Golego
     * -- night: from 23:00 to 6:50
     *     on:
     * -- day: from 8:00 to 23
     *    off:
     * - Dacha
     * -- night ==  from  23:00 + dop to 6:50
     *      on:  batteryCriticalNightSocWinter = 60, 50, 40; and Winter:
     *      off: // summer:
     * -- day == from 8:00 to (23 + dop)
     *     off
     */
    public void updateOnOfSwitchRelay(double batterySocFromSolarman, double batterySocFromUsr, double totalGridPower) {
        this.updateSwitchReleayDachaAndThermostatFirstFloor(batterySocFromSolarman, totalGridPower);
        boolean nightTariff = isNightTariff(hourNightTariffStartDopGolego, minutesNightTariffStartDopGolego);
        this.updateOnOffSwitchGridRelayGolego(batterySocFromUsr, nightTariff);
        this.updateOnOffSwitchBoilerRelayGolego(nightTariff);
    }

    /**
     * Auto -> night
     * Golego for only day: "on Grid" if < Alarm, after charge 50% - "off Grid"
     */
    public void updateOnOffSwitchGridRelayGolego(double batterySocFromUsr, boolean nightTariff) {
        String relayCodeId = this.getGridRelayCodeIdGolego();
        boolean desiredState = calculateGridDesiredState(batterySocFromUsr, nightTariff);
        processRelayUpdate(relayCodeId, desiredState, nightTariff);
    }

    /**
     * Auto -> night
     */
    public void updateOnOffSwitchBoilerRelayGolego(boolean nightTariff) {
        String relayCodeId = this.getBoilerRelayCodeIdGolego();
        processRelayUpdate(relayCodeId, nightTariff, nightTariff);
    }

    private boolean calculateGridDesiredState(double batterySocFromUsr, boolean nightTariff) {
        if (this.heaterGridOnAutoAllDayGolego) {
            this.isAlarmDayGolego = false;
            return this.getGridRelayCodeGolegoStateOnLine();
        } else if (nightTariff) {
            this.isAlarmDayGolego = false;
            return batteryCriticalOrHeatNightSwitchRelayGolego(batterySocFromUsr);
        } else { // Day: !nightTariff
            this.batteryCriticalOrHeatNightGolego = false;
            if (batterySocFromUsr >= 0 && batterySocFromUsr < MIN_DISCHARGING_DAY_45.getSoc()) {
                this.isAlarmDayGolego = true;
                return true;
            } else if (batterySocFromUsr >= 0 && this.isAlarmDayGolego) {
                if (batterySocFromUsr >= NOT_CHARGING_DAY_MORE_70.getSoc()) {
                    this.isAlarmDayGolego = false;
                    return false;
                } else {
                    return true;
                }
            }
            return false;
        }
    }

    private void processRelayUpdate(String relayCodeId, boolean desiredState, boolean nightTariff) {
        Device device = this.devices.getDevIds().get(relayCodeId);
        if (device == null || device.currentStateOnLine() == null || !device.currentStateOnLine().getValue()) {
            String relayName = device == null ? "no name" : device.getName();
            log.error("Device Relay Golego [{}] switch [{}] is null or offline... update skipped.", relayName, relayCodeId);
            return;
        }

        DeviceUpdate deviceUpdate = getDeviceUpdate(desiredState, device);
        if (this.devicesChangeHandleControlGolego) { // Ручне керування
            deviceUpdate.setValueNew(deviceUpdate.getValueOld());
        }

        if (!deviceUpdate.isUpdate()) {
            log.info("Relay switch: [{}] not Update. [{}] changeValue [{}] currentValue [{}]",
                    device.getName(),
                    deviceUpdate.getFieldNameValueUpdate(),
                    deviceUpdate.getValueNew(),
                    deviceUpdate.getValueOld());
            return;
        }

        boolean finalState = Boolean.TRUE.equals(deviceUpdate.getValueNewAsBoolean());
        log.info("Relay switch [{}] updated to [{}], night tariff: [{}].",
                device.getName(),
                finalState ? "on" : "off",
                nightTariff);

        Map<Device, DeviceUpdate> queueUpdate = new ConcurrentHashMap<>();
        queueUpdate.put(device, deviceUpdate);

        queueLock.lock();
        try {
            updateThermostats(queueUpdate, false);
        } finally {
            queueLock.unlock();
        }
    }

    public void updateSwitchRelayDacha(Device device, boolean paramOnOff) {
        Map<Device, DeviceUpdate> queueUpdate = new ConcurrentHashMap<>();

        if (this.heaterGridOnAutoAllDayDacha) {
            paramOnOff = this.getGridRelayCodeDachaStateOnLine();
        }

        DeviceUpdate deviceUpdate = getDeviceUpdate(paramOnOff, device);
        if (!isSwitchRelayAfterNightOff() && this.devicesChangeHandleControlDacha) {
            deviceUpdate.setValueNew(deviceUpdate.getValueOld());
        }
        if (deviceUpdate.isUpdate()) {
            log.info("Grid Relay Dacha switch: [{}] updated to [{}], night tariff: [{}].", device.getName(), paramOnOff ? "on" : "off",  isNightTariff(hourNightTariffStartDopDacha, minutesNightTariffStartDopDacha));
            queueUpdate.put(device, deviceUpdate);
        } else {
            log.info("Grid Relay Dacha switch: [{}] not Update. [{}] changeValue [{}] currentValue [{}]",
                    device.getName(), deviceUpdate.getFieldNameValueUpdate(), deviceUpdate.getValueNew(), deviceUpdate.getValueOld());
        }
        queueLock.lock();
        try {
            updateThermostats(queueUpdate, false);
        } finally {
            queueLock.unlock();
        }
    }

    private String getGridRelayCode(String gridRelayDopPrefix) {
        if (this.devices != null && this.devices.getDevIds() != null) {
            for (Entry<String, Device> deviceId : this.devices.getDevIds().entrySet()) {
                if (gridRelayDopPrefix.equals(deviceId.getValue().getValueSetMaxOn())) {
                    return deviceId.getKey();
                }
            }
        }
        return null;
    }

    /**
     *  If the temperatureIn Kuhny <= 2  -> on Always
     */
    public void updateSwitchReleayDachaAndThermostatFirstFloor(double batterySocFromSolarman, double totalGridPower) {
        log.info("updateGridRelayDachaSwitchOffOnFirstFloor start: heaterGridOnAutoAllDayDacha [{}], devicesChangeHandleControlDacha [{}], heaterNightAutoOnDachaWinter [{}], SeasonsID [{}], batteryCriticalNightSocWinter [{}]",
                this.heaterGridOnAutoAllDayDacha, this.devicesChangeHandleControlDacha, this.heaterNightAutoOnDachaWinter,
                this.solarmanStationsService.getSolarmanStation().getSeasonsId(), this.batteryCriticalNightSocWinterDacha);
        var devIds = this.devices != null ? this.devices.getDevIds() : null;
        log.info("devices != null [{}], devIds != null [{}], deviceIdTempScaleKuhny exists [{}]",
                this.devices != null,
                devIds != null,
                devIds != null && devIds.get(deviceIdTempScaleKuhny) != null);

        if (this.devices != null && this.devices.getDevIds().get(deviceIdTempScaleKuhny) != null) {
            Integer tempCurKuhny = (Integer) this.devices.getDevIds().get(deviceIdTempScaleKuhny).getStatus().get(tempCurrentKey).getValue();
            if (tempCurKuhny != null) {
                Integer thermostatValueNew = this.getDeviceProperties().getTempSetMin();
                boolean thermostatSwitchOffOnNew = false;
                boolean gridRelayDachaStateOnLine = this.getGridRelayCodeDachaStateOnLine();
                boolean gridRelayDachaSwitchOffOnOLd = this.getGridRelayCodeDachaStateSwitch();
                boolean gridRelayDachaSwitchOffOnNew = gridRelayDachaSwitchOffOnOLd;
                boolean isUpdateSwitchThermostat = false;
                String msg = null;
                tempCurKuhny = tempCurKuhny / 10;
                if (tempCurKuhny <= tempCurrentKuhnyMin) { // tempMin
                    isUpdateSwitchThermostat = true;
                    gridRelayDachaSwitchOffOnNew = true;
                    thermostatSwitchOffOnNew = true;
                    thermostatValueNew = this.getDeviceProperties().getTempSetMin();
                    msg = "Critical temperature at the Country House: [" + tempCurKuhny + "].";
                } else if (batterySocFromSolarman <= ALARM.getSoc()){
                    gridRelayDachaSwitchOffOnNew = true;
                    msg = "Critical SOC at the Country House: [" + batterySocFromSolarman + "] %.";
                } else if (this.solarmanStationsService.getSolarmanStation().getSeasonsId() == Seasons.SUMMER.getSeasonsId()) {
                    gridRelayDachaSwitchOffOnNew = false;
                } else {
                    if (isSwitchRelayAfterNightOff()) {
                        isUpdateSwitchThermostat = true;
                        gridRelayDachaSwitchOffOnNew = false;
                        thermostatValueNew = this.getDeviceProperties().getTempSetMin();
                    } else {
                        if (this.heaterGridOnAutoAllDayDacha) {
                            if (gridRelayDachaStateOnLine) {
                                isUpdateSwitchThermostat = true;
                                gridRelayDachaSwitchOffOnNew = true;
                                if(totalGridPower <= 0){
                                    thermostatValueNew = this.getDeviceProperties().getTempSetMin();
                                } else {
                                    thermostatSwitchOffOnNew = true;
                                    thermostatValueNew = this.getDeviceProperties().getTempSetMax();
                                }
                            } else {
                                isUpdateSwitchThermostat = true;
                                thermostatValueNew = this.getDeviceProperties().getTempSetMin();
                            }
                        } else if (this.heaterNightAutoOnDachaWinter) {// auto night in winter  if grid - on
                            thermostatValueNew = this.updateHeaterDachaFirstWinterAuto(gridRelayDachaStateOnLine, batterySocFromSolarman);
                            isUpdateSwitchThermostat = true;
                            if (this.getDeviceProperties().getTempSetMin().equals(thermostatValueNew)) {
                                gridRelayDachaSwitchOffOnNew = false;
                            } else {
                                gridRelayDachaSwitchOffOnNew = true;
                                thermostatSwitchOffOnNew = true;
                            }
                            if (totalGridPower <= 0){
                                thermostatSwitchOffOnNew = false;
                                thermostatValueNew = this.getDeviceProperties().getTempSetMin();
                            }
                        } else if (!this.devicesChangeHandleControlDacha) {
                            Integer thermostatValueForGridSwitch = this.updateHeaterDachaFirstWinterAuto(gridRelayDachaStateOnLine, batterySocFromSolarman);
                            // is not handler + winter +  night + batteryCriticalNightSocWinter
                            gridRelayDachaSwitchOffOnNew = !this.getDeviceProperties().getTempSetMin().equals(thermostatValueForGridSwitch);
                        }
                    }
                }

                if (msg != null) {
                    this.updateMessageAlarmToTelegram(msg);
                }

                if (gridRelayDachaSwitchOffOnOLd != gridRelayDachaSwitchOffOnNew) {
                    Device device = this.devices.getDevIds().get(this.getGridRelayCodeIdDacha());
                    this.updateSwitchRelayDacha(device, gridRelayDachaSwitchOffOnNew);
                    log.info("updateGridRelayDachaSwitchOffOnFirstFloor: [{}] msgError: [{}]", gridRelayDachaSwitchOffOnNew, msg == null ? "empty" : msg);
                }

                if (isUpdateSwitchThermostat) {
                    // update temp switch
                    String[] filters = getDeviceProperties().getCategoryForControlPowers();
                    Map<Device, DeviceUpdate> queueUpdateSwitch = new ConcurrentHashMap<>();
                    for (Map.Entry<String, Device> entry : this.devices.getDevIds().entrySet()) {
                        if (!deviceId3_floor.equals(entry.getKey()) &&
                                !deviceIdBadRoom.equals(entry.getKey())) {
                            this.deviceUpdateCategory(entry.getValue(), filters, queueUpdateSwitch, thermostatSwitchOffOnNew); // on/off term
                        }
                    }
                    queueLock.lock();
                    try {
                        updateThermostats(queueUpdateSwitch, false);
                    } finally {
                        queueLock.unlock();
                    }
                    // update temp Value
                    Map<Device, DeviceUpdate> queueUpdateValue = new ConcurrentHashMap<>();
                    for (Map.Entry<String, Device> entry : this.devices.getDevIds().entrySet()) {
                        if (!deviceId3_floor.equals(entry.getKey()) &&
                                !deviceIdBadRoom.equals(entry.getKey())) {
                            this.deviceUpdateCategory(entry.getValue(), filters, queueUpdateValue, thermostatValueNew); // on/off term
                        }
                    }
                    queueLock.lock();
                    try {
                        updateThermostats(queueUpdateValue, false);
                    } finally {
                        queueLock.unlock();
                    }

                }
            } else {
                log.error("UpdateSwitchThermostatTemp. Device Kuhny is null, Devices not Update.");
            }
        } else {
            log.error("UpdateSwitchThermostatTemp. Devices is null, Devices not Update.");
        }
    }

    private Integer updateHeaterDachaFirstWinterAuto(boolean switchOnLine, double batterySocCur) {
        if ( batteryCriticalOrHeatNightSwitchRelayDachaOnOffWinter(batterySocCur) && switchOnLine) {
                    return this.getDeviceProperties().getTempSetMax();
        }
        return this.getDeviceProperties().getTempSetMin();
    }

    private void deviceUpdateCategory(Device device, String[] filters, Map<Device, DeviceUpdate> queueUpdate, Object valueNew) {
        if (!isCategoryMatch(device.getCategory(), filters)) {
            return;
        }
        if (isDeviceInHandleMode(device.getId())) {
            log.info("UpdateCategory: Device: [{}] skipped - MANUAL/HANDLE mode is active", device.getName());
            return;
        }
        DeviceUpdate deviceUpdate = getDeviceUpdate(valueNew, device);
        if (deviceUpdate.isUpdate()) {
            queueUpdate.put(device, deviceUpdate);
            log.info("UpdateCategory: Device: [{}] added to queue. New value: [{}]",
                    device.getName(), deviceUpdate.getValueNew());
        } else {
            log.info("UpdateCategory: Device: [{}] not Update. [{}] changeValue [{}] currentValue [{}]",
                    device.getName(), deviceUpdate.getFieldNameValueUpdate(),
                    deviceUpdate.getValueNew(), deviceUpdate.getValueOld());
        }
    }

    private boolean isCategoryMatch(String deviceCategory, String[] filters) {
        if (deviceCategory == null || filters == null) return false;
        for (String f : filters) {
            if (f.equals(deviceCategory)) return true;
        }
        return false;
    }


    /**
     * battery is charge/discharge  if night and Winter
     * працює тільки взимку + нічний тариф + тільки для dacha
     * якщо SOC батареї падає нижче критичного, фіксує стан batteryCriticalOrHeatNightWinter = true
     * після цього повертає true завжди, доки не закінчиться ніч або зима
     * paramOnOff = true/false if: is NightTariff && this.getHourChargeBattery() in NightTariff && Winter
     * -- HourChargeBattery < 7 ... =>  HourChargeBattery >= 1:30
     * --if batterySocFromSolarman <= batteryCriticalNightSocWinter → critical night mode ON = true => 60%/50%/40%
     */
    public boolean batteryCriticalOrHeatNightSwitchRelayDachaOnOffWinter(double batterySocFromSolarman) {
        boolean isWinter = this.solarmanStationsService.getSolarmanStation().getSeasonsId() == Seasons.WINTER.getSeasonsId();

        if (!isWinter || !isNightTariff(hourNightTariffStartDopDacha, minutesNightTariffStartDopDacha)) { // summer or day
            this.batteryCriticalOrHeatNightDachaWinter = false;
            return false;
        }

        if (this.batteryCriticalOrHeatNightDachaWinter) {
            return true;
        }

        if (batterySocFromSolarman <= this.batteryCriticalNightSocWinterDacha) {
            this.batteryCriticalOrHeatNightDachaWinter = true;
            return true;
        }

        return false;
    }

    public boolean batteryCriticalOrHeatNightSwitchRelayGolego(double batterySocFromSolarman) {
        if (this.batteryCriticalOrHeatNightGolego) {
            return true;
        }
        if (batterySocFromSolarman  <= this.batteryCriticalNightSocWinterGolego) {
            this.batteryCriticalOrHeatNightGolego = true;
            return true;
        }
        return false;
    }

    private boolean tryPutToQueue(Map<Device, DeviceUpdate> queue, Device device, DeviceUpdate update) {
        // 1. Перевірка на ручний режим
        if (isDeviceInHandleMode(device.getId())) {
            log.info("Device: [{}] skipped - MANUAL/HANDLE mode active", device.getName());
            return false;
        }
        // 2. Перевірка, чи взагалі потрібне оновлення
        if (!update.isUpdate()) {
            return false;
        }

        queue.put(device, update);
        return true;
    }

    public Map.Entry<Long, Boolean> getLastUpdateTimeGridStatusInfoDacha() {
        if (this.lastUpdateTimeGridStatusInfoDacha == null) {
            Boolean switchState = getGridRelayCodeDachaStateSwitch();
            this.lastUpdateTimeGridStatusInfoDacha = Map.entry(
                    System.currentTimeMillis(),
                    Boolean.TRUE.equals(switchState)
            );
        }
        return this.lastUpdateTimeGridStatusInfoDacha;
    }

    public Map.Entry<Long, Boolean> getLastUpdateTimeGridStatusInfoGolego() {
        if (this.lastUpdateTimeGridStatusInfoGolego == null) {
            Boolean switchState = getGridRelayCodeGolegoStateSwitch();
            this.lastUpdateTimeGridStatusInfoGolego = Map.entry(
                    System.currentTimeMillis(),
                    Boolean.TRUE.equals(switchState)
            );
        }
        return this.lastUpdateTimeGridStatusInfoGolego;
    }
}

