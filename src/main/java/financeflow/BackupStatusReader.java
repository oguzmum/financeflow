package financeflow;

import generated.financeflow.api.model.BackupStatus;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Reads the backup state for the warning banner (ADR-0012 §4): the {@code status.json} that the host's dump script
 * ({@code deploy/mac/backup.sh}) writes into the dump folder, mounted read-only. Read on every request: one tiny file,
 * and the banner must never show a stale "all fine".
 *
 * <p>Warns when there is no dump yet, the newest dump is older than 35 days (monthly dump + a few days for a Mac that
 * was off), or the last run failed. Without a configured directory (development) the state is {@code off}.
 */
@Component
class BackupStatusReader {

    static final Duration MAX_DUMP_AGE = Duration.ofDays(35);
    static final String STATUS_FILE = "status.json";

    private static final DateTimeFormatter GERMAN = DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm 'Uhr'");

    private final Optional<Path> dir;
    private final ObjectMapper json;
    private final Clock clock;

    BackupStatusReader(
            @Value("${financeflow.backup.status-dir:}") String dir, ObjectMapper json, ObjectProvider<Clock> clock) {
        this.dir = dir.isBlank() ? Optional.empty() : Optional.of(Path.of(dir));
        this.json = json;
        this.clock = clock.getIfAvailable(Clock::systemDefaultZone);
    }

    BackupStatus read() {
        if (dir.isEmpty()) {
            return new BackupStatus(BackupStatus.StateEnum.OFF, List.of());
        }
        var status = new BackupStatus(BackupStatus.StateEnum.OK, new ArrayList<>());
        if (!readStatusFile(dir.get().resolve(STATUS_FILE), status)) {
            return status;
        }
        if (status.getLastDumpAt() == null) {
            warn(status, "Es gibt noch keine Sicherung.");
        } else if (Duration.between(status.getLastDumpAt(), OffsetDateTime.now(clock))
                        .compareTo(MAX_DUMP_AGE)
                > 0) {
            warn(
                    status,
                    "Die letzte Sicherung ist vom " + german(status.getLastDumpAt()) + ", also älter als "
                            + MAX_DUMP_AGE.toDays() + " Tage.");
        }
        return status;
    }

    /** False if the file is unreadable (already warned); a missing file just means no dump yet. */
    private boolean readStatusFile(Path file, BackupStatus status) {
        JsonNode root;
        try {
            root = json.readTree(Files.readString(file, StandardCharsets.UTF_8));
        } catch (NoSuchFileException e) {
            return true;
        } catch (IOException | JacksonException e) {
            warn(status, "Der Sicherungsstatus ist nicht lesbar (" + STATUS_FILE + ").");
            return false;
        }
        var lastRun = root.path("lastRun");
        status.setLastRunAt(time(lastRun.path("finishedAt")));
        if (lastRun.path("ok").isBoolean()) {
            status.setLastRunOk(lastRun.path("ok").booleanValue());
            if (!lastRun.path("ok").booleanValue()) {
                var message = lastRun.path("message").isString()
                        ? lastRun.path("message").stringValue()
                        : "";
                warn(status, ("Die letzte Sicherung ist fehlgeschlagen. " + message).strip());
            }
        }
        var dump = root.path("lastDump");
        status.setLastDumpAt(time(dump.path("at")));
        if (dump.path("file").isString()) {
            status.setLastDumpFile(dump.path("file").stringValue());
        }
        return true;
    }

    private static OffsetDateTime time(JsonNode node) {
        if (!node.isString()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(node.stringValue());
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private String german(OffsetDateTime time) {
        return GERMAN.format(time.atZoneSameInstant(ZoneId.systemDefault()));
    }

    private static void warn(BackupStatus status, String message) {
        status.setState(BackupStatus.StateEnum.WARNING);
        status.getWarnings().add(message);
    }
}
