package financeflow;

import financeflow.ledger.CaptureSettings;
import financeflow.ledger.domain.CaptureState;
import generated.financeflow.api.SystemApi;
import generated.financeflow.api.model.BackupStatus;
import generated.financeflow.api.model.CaptureSetting;
import generated.financeflow.api.model.CaptureSettingUpdate;
import generated.financeflow.api.model.SystemInfo;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Technical endpoints ({@code api/openapi.yaml}, tag {@code system}): app version, backup status (ADR-0012 §4) and the
 * capture toggle (WP-53). Lives in the root package because it belongs to no domain module.
 */
@RestController
@RequestMapping("/api")
class SystemInfoController implements SystemApi {

    private final String version;
    private final BackupStatusReader backups;
    private final CaptureSettings capture;

    SystemInfoController(
            @Value("${financeflow.version:dev}") String version, BackupStatusReader backups, CaptureSettings capture) {
        this.version = version;
        this.backups = backups;
        this.capture = capture;
    }

    @Override
    public SystemInfo getSystemInfo() {
        return new SystemInfo("FinanceFlow", version, toApi(capture.state()));
    }

    @Override
    public BackupStatus getBackupStatus() {
        return backups.read();
    }

    @Override
    public CaptureSetting updateCaptureSetting(CaptureSettingUpdate body) {
        return toApi(capture.setEnabled(body.getEnabled()));
    }

    private static CaptureSetting toApi(CaptureState state) {
        CaptureSetting setting = new CaptureSetting(state.enabled());
        if (state.enabled()) {
            setting.enabledSince(state.enabledSince());
        }
        return setting;
    }
}
