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

    private static final Instant NOW = Instant.parse("2026-12-06T12:00:00Z");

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

    /** Same shape as deploy/mac/backup.sh writes it. */
    private void status(String lastDumpAt, boolean lastRunOk) throws IOException {
        var dump = lastDumpAt == null ? "null" : """
                        {"file": "financeflow-x.dump", "at": "%s", "sizeBytes": 10, "sha256": "ab"}""".formatted(lastDumpAt);
        Files.writeString(dir.resolve("status.json"), """
                {
                  "version": 2,
                  "lastRun": {"finishedAt": "2026-12-06T11:00:00Z", "ok": %s,
                              "message": "pg_dump fehlgeschlagen: connection refused"},
                  "lastDump": %s
                }
                """.formatted(lastRunOk, dump));
    }

    @Test
    void isOffWithoutADirectory() {
        var status = reader("").read();
        assertThat(status.getState()).isEqualTo(StateEnum.OFF);
        assertThat(status.getWarnings()).isEmpty();
    }

    @Test
    void isOkWithARecentDump() throws IOException {
        status("2026-12-01T10:00:00Z", true);

        var status = reader().read();

        assertThat(status.getState()).isEqualTo(StateEnum.OK);
        assertThat(status.getWarnings()).isEmpty();
        assertThat(status.getLastDumpFile()).isEqualTo("financeflow-x.dump");
        assertThat(status.getLastDumpAt()).isEqualTo(OffsetDateTime.parse("2026-12-01T10:00:00Z"));
        assertThat(status.getLastRunOk()).isTrue();
        assertThat(status.getLastRunAt()).isEqualTo(OffsetDateTime.parse("2026-12-06T11:00:00Z"));
    }

    @Test
    void warnsWhenNothingWasBackedUpYet() {
        var status = reader().read();
        assertThat(status.getState()).isEqualTo(StateEnum.WARNING);
        assertThat(status.getWarnings()).containsExactly("Es gibt noch keine Sicherung.");
    }

    @Test
    void warnsWhenTheDumpIsOlderThan35Days() throws IOException {
        status("2026-11-01T11:59:00Z", true); // 35 days 1 min before NOW

        assertThat(reader().read().getWarnings()).singleElement().asString().contains("älter als 35 Tage");
    }

    @Test
    void acceptsADumpOfExactly35Days() throws IOException {
        status("2026-11-01T12:00:00Z", true);

        assertThat(reader().read().getState()).isEqualTo(StateEnum.OK);
    }

    @Test
    void warnsAboutAFailedRunEvenIfTheLastDumpIsStillRecent() throws IOException {
        status("2026-12-01T10:00:00Z", false);

        var status = reader().read();

        assertThat(status.getLastRunOk()).isFalse();
        assertThat(status.getWarnings())
                .containsExactly("Die letzte Sicherung ist fehlgeschlagen. pg_dump fehlgeschlagen: connection refused");
    }

    @Test
    void warnsTwiceWhenTheFirstRunFailed() throws IOException {
        status(null, false);

        assertThat(reader().read().getWarnings())
                .containsExactly(
                        "Die letzte Sicherung ist fehlgeschlagen. pg_dump fehlgeschlagen: connection refused",
                        "Es gibt noch keine Sicherung.");
    }

    @Test
    void warnsAboutAnUnreadableFileInsteadOfFailing() throws IOException {
        Files.writeString(dir.resolve("status.json"), "{ not json");

        assertThat(reader().read().getWarnings())
                .containsExactly("Der Sicherungsstatus ist nicht lesbar (status.json).");
    }
}
