package org.nickas21.smart.data.dataEntityDto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.nickas21.smart.tuya.tuyaEntity.DeviceStatus;

import java.util.Map;

import static org.nickas21.smart.util.HttpUtil.currentGridRelayGolegoKey;
import static org.nickas21.smart.util.HttpUtil.offOnKey;
import static org.nickas21.smart.util.HttpUtil.powerGridRelayGolegoKey;
import static org.nickas21.smart.util.HttpUtil.voltageGridRelayGolegoKey;

@Slf4j
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class DataGridRelayDto {
    Long timeStamp;
    Boolean switchState;
    boolean gridRelayActive;
    double gridPower;   // Golego: "cur_power"
    double gridVoltage;   // Golego: "cur_current"
    double gridCurrent;   // Golego: "cur_current"

    public DataGridRelayDto(Map<String, DeviceStatus> deviceStatus) {
        if (deviceStatus.containsKey(powerGridRelayGolegoKey)) {
            this.gridPower = getDouble(deviceStatus, powerGridRelayGolegoKey) / 10;
            this.timeStamp = deviceStatus.get(powerGridRelayGolegoKey).getEventTime();
        }
        if (deviceStatus.containsKey(voltageGridRelayGolegoKey)) {
            this.gridVoltage = getDouble(deviceStatus, voltageGridRelayGolegoKey) / 10;
            if (this.timeStamp == null) this.timeStamp = deviceStatus.get(voltageGridRelayGolegoKey).getEventTime();
        }
        if (deviceStatus.containsKey(currentGridRelayGolegoKey)) {
            this.gridCurrent = getDouble(deviceStatus, currentGridRelayGolegoKey) / 10;
        }
        if (deviceStatus.containsKey(offOnKey)) {
            this.switchState = Boolean.TRUE.equals(deviceStatus.get(offOnKey).getValue());
            if (this.timeStamp == null) this.timeStamp = deviceStatus.get(offOnKey).getEventTime();
        }
    }

    private double getDouble(Map<String, DeviceStatus> map, String key) {
        try {
            if (map == null || !map.containsKey(key)) {
                return 0.0;
            }
            DeviceStatus status = map.get(key);
            if (status == null || status.getValue() == null) {
                return 0.0;
            }
            Object value = status.getValue();
            if (value instanceof Number) {
                return ((Number) value).doubleValue();
            }
            if (value instanceof String) {
                return Double.parseDouble((String) value);
            }
        } catch (Exception e) {
            log.warn("Cannot status key {}: {}", key, e.getMessage());
        }
        return 0.0;
    }
}

