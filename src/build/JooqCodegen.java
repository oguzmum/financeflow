import java.nio.file.Path;
import org.flywaydb.core.Flyway;
import org.jooq.codegen.GenerationTool;
import org.jooq.meta.jaxb.Configuration;
import org.jooq.meta.jaxb.Database;
import org.jooq.meta.jaxb.ForcedType;
import org.jooq.meta.jaxb.Generator;
import org.jooq.meta.jaxb.Jdbc;
import org.jooq.meta.jaxb.Target;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Build-time jOOQ code generation (ADR-0006).
 *
 * <p>Starts a throwaway PostgreSQL with Testcontainers, applies the Flyway migrations and generates jOOQ classes from
 * the resulting real schema. Run by Maven (exec-maven-plugin, generate-sources) via the Java source launcher.
 *
 * <p>Without Docker: set JOOQ_CODEGEN_JDBC_URL (+ _USER, _PASSWORD) to an empty database you can throw away, or skip
 * generation with -Djooq.codegen.skip=true.
 *
 * <p>Arguments: migrationsDir targetDir packageName postgresImage
 */
public class JooqCodegen {

    public static void main(String[] args) throws Exception {
        if (args.length != 4) {
            throw new IllegalArgumentException("usage: JooqCodegen <migrationsDir> <targetDir> <package> <image>");
        }
        Path migrations = Path.of(args[0]).toAbsolutePath();
        Path target = Path.of(args[1]).toAbsolutePath();
        String packageName = args[2];
        String image = args[3];

        String externalUrl = System.getenv("JOOQ_CODEGEN_JDBC_URL");
        if (externalUrl != null && !externalUrl.isBlank()) {
            generate(
                    externalUrl,
                    System.getenv("JOOQ_CODEGEN_JDBC_USER"),
                    System.getenv("JOOQ_CODEGEN_JDBC_PASSWORD"),
                    migrations,
                    target,
                    packageName);
            return;
        }

        try (var postgres =
                new PostgreSQLContainer(DockerImageName.parse(image).asCompatibleSubstituteFor("postgres"))) {
            postgres.start();
            generate(
                    postgres.getJdbcUrl(),
                    postgres.getUsername(),
                    postgres.getPassword(),
                    migrations,
                    target,
                    packageName);
        }
    }

    private static void generate(
            String url, String user, String password, Path migrations, Path target, String packageName)
            throws Exception {
        Flyway.configure()
                .dataSource(url, user, password)
                .locations("filesystem:" + migrations)
                .load()
                .migrate();

        GenerationTool.generate(new Configuration()
                .withJdbc(new Jdbc()
                        .withDriver("org.postgresql.Driver")
                        .withUrl(url)
                        .withUser(user)
                        .withPassword(password))
                .withGenerator(new Generator()
                        .withDatabase(new Database()
                                .withName("org.jooq.meta.postgres.PostgresDatabase")
                                .withInputSchema("public")
                                .withExcludes("flyway_schema_history")
                                // Amounts are Money, not raw long cents (ADR-0001, ADR-0006)
                                .withForcedTypes(new ForcedType()
                                        .withUserType("financeflow.shared.Money")
                                        .withConverter("org.jooq.Converter.ofNullable(Long.class,"
                                                + " financeflow.shared.Money.class,"
                                                + " financeflow.shared.Money::ofCents,"
                                                + " financeflow.shared.Money::cents)")
                                        .withIncludeExpression(
                                                ".*\\.(booking|account_movement|standing_order_amount)\\.amount")
                                        .withIncludeTypes("BIGINT")))
                        .withTarget(new Target()
                                .withPackageName(packageName)
                                .withDirectory(target.toString())
                                .withClean(true))));
    }
}
