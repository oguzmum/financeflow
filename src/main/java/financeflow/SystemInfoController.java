package financeflow;

import generated.financeflow.api.SystemApi;
import generated.financeflow.api.model.BackupStatus;
import generated.financeflow.api.model.SystemInfo;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Technical endpoints ({@code api/openapi.yaml}, tag {@code system}): app version and backup status (ADR-0007 §5).
 * Lives in the root package because it belongs to no domain module.
 */
@RestController
@RequestMapping("/api")
class SystemInfoController implements SystemApi {

    private final String version;
    private final BackupStatusReader backups;

    SystemInfoController(@Value("${financeflow.version:dev}") String version, BackupStatusReader backups) {
        this.version = version;
        this.backups = backups;
    }

    @Override
    public SystemInfo getSystemInfo() {
        return new SystemInfo("FinanceFlow", version);
    }

    @Override
    public BackupStatus getBackupStatus() {
        return backups.read();
    }
}
