package financeflow;

import static org.assertj.core.api.Assertions.assertThat;

import generated.financeflow.api.model.BackupStatus.StateEnum;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import tools.jackson.databind.json.JsonMapper;

class BackupStatusReaderTest {

    private static final Instant NOW = Instant.parse("2026-11-17T12:00:00Z");

    @TempDir
    Path dir;

    private BackupStatusReader reader(String directory) {
        var clocks = new StaticListableBeanFactory();
        clocks.addBean("clock", Clock.fixed(NOW, ZoneOffset.UTC));
        return new BackupStatusReader(directory, JsonMapper.builder().build(), clocks.getBeanProvider(Clock.class));
    }

    private BackupStatusReader reader() {
        return reader(dir.toString());
    }

    private void status(String lastVerifiedAt, boolean lastRunOk) throws IOException {
        Files.writeString(dir.resolve("status.json"), """
                {
                  "version": 1,
                  "lastRun": {"kind": "daily", "file": "daily-x.dump", "finishedAt": "2026-11-17T02:31:00+01:00",
                              "ok": %s, "message": "Restore-Prüfung fehlgeschlagen: Werte weichen ab"},
                  "lastVerified": {"file": "daily-x.dump", "sha256": "ab", "at": "%s", "sizeBytes": 10}
                }
                """.formatted(lastRunOk, lastVerifiedAt));
    }

    private void offsite(String at) throws IOException {
        Files.writeString(dir.resolve("last-offsite-copy"), at + " daily-x.dump\n");
    }

    @Test
    void isOffWithoutADirectory() {
        var status = reader("").read();
        assertThat(status.getState()).isEqualTo(StateEnum.OFF);
        assertThat(status.getWarnings()).isEmpty();
    }

    @Test
    void isOkWithAFreshVerifiedDumpAndARecentMacCopy() throws IOException {
        status("2026-11-17T02:31:00+01:00", true);
        offsite("2026-11-16T20:00:00Z");

        var status = reader().read();

        assertThat(status.getState()).isEqualTo(StateEnum.OK);
        assertThat(status.getWarnings()).isEmpty();
        assertThat(status.getLastVerifiedFile()).isEqualTo("daily-x.dump");
        assertThat(status.getLastVerifiedAt()).isEqualTo(OffsetDateTime.parse("2026-11-17T02:31:00+01:00"));
        assertThat(status.getLastRunOk()).isTrue();
        assertThat(status.getOffsiteCopyAt()).isEqualTo(OffsetDateTime.parse("2026-11-16T20:00:00Z"));
    }

    @Test
    void warnsWhenNothingWasBackedUpYet() {
        var status = reader().read();
        assertThat(status.getState()).isEqualTo(StateEnum.WARNING);
        assertThat(status.getWarnings())
                .containsExactly("Es gibt noch keine geprüfte Sicherung.", "Es gibt noch keine Kopie auf dem MacBook.");
    }

    @Test
    void warnsWhenTheVerifiedDumpIsOlderThan26Hours() throws IOException {
        status("2026-11-16T09:59:00Z", true); // 26 h 1 min before NOW
        offsite("2026-11-17T08:00:00Z");

        assertThat(reader().read().getWarnings()).singleElement().asString().contains("älter als 26 Stunden");
    }

    @Test
    void acceptsAVerifiedDumpOfExactly26Hours() throws IOException {
        status("2026-11-16T10:00:00Z", true);
        offsite("2026-11-17T08:00:00Z");

        assertThat(reader().read().getState()).isEqualTo(StateEnum.OK);
    }

    @Test
    void warnsAboutAFailedRunEvenIfAnOlderDumpIsStillFresh() throws IOException {
        status("2026-11-17T01:00:00Z", false);
        offsite("2026-11-17T08:00:00Z");

        var status = reader().read();

        assertThat(status.getLastRunOk()).isFalse();
        assertThat(status.getWarnings())
                .containsExactly(
                        "Die letzte Sicherung ist fehlgeschlagen. Restore-Prüfung fehlgeschlagen: Werte weichen ab");
    }

    @Test
    void warnsWhenTheMacCopyIsOlderThan3Days() throws IOException {
        status("2026-11-17T01:00:00Z", true);
        offsite("2026-11-14T11:59:00Z");

        assertThat(reader().read().getWarnings()).singleElement().asString().contains("älter als 3 Tage");
    }

    @Test
    void warnsAboutUnreadableFilesInsteadOfFailing() throws IOException {
        Files.writeString(dir.resolve("status.json"), "{ not json");
        Files.writeString(dir.resolve("last-offsite-copy"), "gestern\n");

        var warnings = reader().read().getWarnings();

        assertThat(warnings)
                .contains(
                        "Der Sicherungsstatus ist nicht lesbar (status.json).",
                        "Die Markierung der MacBook-Kopie ist nicht lesbar (last-offsite-copy).");
    }
}
