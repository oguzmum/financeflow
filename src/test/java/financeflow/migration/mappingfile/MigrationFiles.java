package financeflow.migration.mappingfile;

import financeflow.migration.domain.MigrationFileResult;
import java.nio.charset.StandardCharsets;

/** Gives tests in other packages access to the package-private YAML reader. */
public final class MigrationFiles {

    private MigrationFiles() {}

    public static MigrationFileResult read(String yaml) {
        return new YamlMigrationFileReader().read(yaml.getBytes(StandardCharsets.UTF_8));
    }
}
