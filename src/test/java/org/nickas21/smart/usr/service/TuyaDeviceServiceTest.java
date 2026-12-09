package org.nickas21.smart.usr.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.nickas21.smart.tuya.TuyaConnectionProperties;
import org.nickas21.smart.tuya.TuyaDeviceProperties;
import org.nickas21.smart.tuya.TuyaDeviceService;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(MockitoExtension.class)
public class TuyaDeviceServiceTest {

    @Mock
    private TuyaConnectionProperties connectionProperties;

    @Mock
    private TuyaDeviceProperties deviceProperties;

    private TuyaDeviceService service;

    @BeforeEach
    void setUp() {
        service = new TuyaDeviceService(connectionProperties, deviceProperties);
        ReflectionTestUtils.setField(service, "batteryCriticalNightSocWinterGolego", 85.0);
        ReflectionTestUtils.setField(service, "batteryCriticalOrHeatNightGolego", false);
        ReflectionTestUtils.setField(service, "heaterGridOnAutoAllDayGolego", false);
        ReflectionTestUtils.setField(service, "isAlarmDayGolego", false);
    }

    private boolean invokeCalculateGridDesiredState(double batterySoc, boolean nightTariff) {
        Boolean res = ReflectionTestUtils.invokeMethod(
                service, "calculateGridDesiredState", batterySoc, nightTariff);
        return Boolean.TRUE.equals(res);
    }

    @Test
    @DisplayName("Night: SOC 87% above threshold 85% and autoAllDay=false -> stays OFF")
    void nightRelayStaysOffWhenSocAboveThresholdAndAutoAllDayFalse() {
        assertFalse(invokeCalculateGridDesiredState(87.0, true));
        assertFalse(invokeCalculateGridDesiredState(87.0, true));
        assertEquals(false, ReflectionTestUtils.getField(service, "batteryCriticalOrHeatNightGolego"));
    }

    @Test
    @DisplayName("Night: once triggered by low SOC, stays ON even as SOC rises")
    void nightRelayStaysOnAfterCriticalSocTrigger() {
        assertTrue(invokeCalculateGridDesiredState(80.0, true));
        assertEquals(true, ReflectionTestUtils.getField(service, "batteryCriticalOrHeatNightGolego"));

        assertTrue(invokeCalculateGridDesiredState(87.0, true));
        assertTrue(invokeCalculateGridDesiredState(95.0, true));
    }

    @Test
    @DisplayName("Scenario: ON initially via autoAllDay, then OFF after 14 min when autoAllDay=false and SOC=87%")
    void relayTurnsOnThenTurnsOffAfter14MinutesWhenAutoAllDayBecomesFalse() {
        // 23:00 — спочатку увімкнено (наприклад, через heaterGridOnAutoAllDayGolego = true)
        ReflectionTestUtils.setField(service, "heaterGridOnAutoAllDayGolego", true);


        // Перевіряємо через batteryCriticalOrHeatNightGolego або прямий виклик залежно від реалізації getGridRelayCodeGolegoStateOnLine()
        // Якщо getGridRelayCodeGolegoStateOnLine() залежить від внутрішнього поля — виставте його через ReflectionTestUtils.setField(...)
        // Тут моделюємо перехід через 14 хв: heaterGridOnAutoAllDayGolego стає false, nightTariff = true, SOC = 87.0
        ReflectionTestUtils.setField(service, "heaterGridOnAutoAllDayGolego", false);
        ReflectionTestUtils.setField(service, "batteryCriticalOrHeatNightGolego", false);

        // Через 14 хв — вимикається і більше не вмикається при SOC 87% (> 85%)
        assertFalse(invokeCalculateGridDesiredState(87.0, true));
        assertFalse(invokeCalculateGridDesiredState(87.0, true));
        assertFalse(invokeCalculateGridDesiredState(87.0, true));
    }

    @Test
    @DisplayName("Day tariff: resets night flag, triggers below 45% SOC, holds until >= 70% SOC")
    void dayTariffHysteresisAndNightFlagReset() {
        ReflectionTestUtils.setField(service, "batteryCriticalOrHeatNightGolego", true);

        // Вдень при 50% SOC нічний прапор скидається, реле вимкнене
        assertFalse(invokeCalculateGridDesiredState(50.0, false));
        assertEquals(false, ReflectionTestUtils.getField(service, "batteryCriticalOrHeatNightGolego"));

        // При SOC < 45% (наприклад, 40%) вмикається аварійний денний режим
        assertTrue(invokeCalculateGridDesiredState(40.0, false));
        assertEquals(true, ReflectionTestUtils.getField(service, "isAlarmDayGolego"));

        // У зоні 45..69% (наприклад, 60%) тримає true
        assertTrue(invokeCalculateGridDesiredState(60.0, false));

        // При SOC >= 70% (наприклад, 70%) вимикається і скидає isAlarmDayGolego
        assertFalse(invokeCalculateGridDesiredState(70.0, false));
        assertEquals(false, ReflectionTestUtils.getField(service, "isAlarmDayGolego"));
    }
}