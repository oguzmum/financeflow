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
 * Reads the backup state for the warning banner (ADR-0007 §5): the sidecar's {@code status.json} and the MacBook's
 * {@code last-offsite-copy} marker, both in the dump directory (mounted read-only). Read on every request: two tiny
 * files, and the banner must never show a stale "all fine".
 *
 * <p>Warns when the last verified dump is older than 26 h, the last run failed, or the Mac's copy is older than 3 days.
 * Without a configured directory (development) the state is {@code off} and nothing is shown.
 */
@Component
class BackupStatusReader {

    static final Duration MAX_VERIFIED_AGE = Duration.ofHours(26);
    static final Duration MAX_OFFSITE_AGE = Duration.ofDays(3);
    static final String STATUS_FILE = "status.json";
    static final String OFFSITE_MARKER = "last-offsite-copy";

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
        var now = OffsetDateTime.now(clock);

        readStatusFile(dir.get().resolve(STATUS_FILE), status);
        if (status.getLastVerifiedAt() == null) {
            warn(status, "Es gibt noch keine geprüfte Sicherung.");
        } else if (Duration.between(status.getLastVerifiedAt(), now).compareTo(MAX_VERIFIED_AGE) > 0) {
            warn(
                    status,
                    "Die letzte geprüfte Sicherung ist vom " + german(status.getLastVerifiedAt())
                            + ", also älter als 26 Stunden.");
        }

        readOffsiteMarker(dir.get().resolve(OFFSITE_MARKER), status);
        if (status.getOffsiteCopyAt() == null) {
            warn(status, "Es gibt noch keine Kopie auf dem MacBook.");
        } else if (Duration.between(status.getOffsiteCopyAt(), now).compareTo(MAX_OFFSITE_AGE) > 0) {
            warn(
                    status,
                    "Die Kopie auf dem MacBook ist vom " + german(status.getOffsiteCopyAt())
                            + ", also älter als 3 Tage.");
        }
        return status;
    }

    private void readStatusFile(Path file, BackupStatus status) {
        JsonNode root;
        try {
            root = json.readTree(Files.readString(file, StandardCharsets.UTF_8));
        } catch (NoSuchFileException e) {
            return;
        } catch (IOException | JacksonException e) {
            warn(status, "Der Sicherungsstatus ist nicht lesbar (" + STATUS_FILE + ").");
            return;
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
        var verified = root.path("lastVerified");
        status.setLastVerifiedAt(time(verified.path("at")));
        if (verified.path("file").isString()) {
            status.setLastVerifiedFile(verified.path("file").stringValue());
        }
    }

    /** The marker is one line written by the Mac's pull job: {@code <ISO-8601 time> <dump file name>}. */
    private void readOffsiteMarker(Path file, BackupStatus status) {
        try {
            var line = Files.readString(file, StandardCharsets.UTF_8).strip();
            var timestamp = line.split("\\s+", 2)[0];
            status.setOffsiteCopyAt(OffsetDateTime.parse(timestamp));
        } catch (NoSuchFileException e) {
            // no copy yet
        } catch (IOException | DateTimeParseException e) {
            warn(status, "Die Markierung der MacBook-Kopie ist nicht lesbar (" + OFFSITE_MARKER + ").");
        }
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
