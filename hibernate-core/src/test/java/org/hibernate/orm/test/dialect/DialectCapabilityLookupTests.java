package org.hibernate.orm.test.dialect;

import java.util.stream.Stream;

import org.hibernate.dialect.CockroachDialect;
import org.hibernate.dialect.DB2Dialect;
import org.hibernate.dialect.DatabaseVersion;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.HANADialect;
import org.hibernate.dialect.HSQLDialect;
import org.hibernate.dialect.MariaDBDialect;
import org.hibernate.dialect.MySQLDialect;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.dialect.SQLServerDialect;
import org.hibernate.dialect.SpannerDialect;
import org.hibernate.dialect.SpannerPostgreSQLDialect;
import org.hibernate.dialect.SybaseASEDialect;
import org.hibernate.dialect.SybaseDialect;
import org.hibernate.orm.test.dialect.resolver.TestingDialectResolutionInfo;

import org.hibernate.testing.orm.junit.Jira;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.dialect.sql.ast.spi.CteSupport.MutationFeature.INSERT_CONFLICT;
import static org.hibernate.dialect.sql.ast.spi.CteSupport.MutationFeature.RETURNING_INTO_CTE;
import static org.hibernate.dialect.sql.ast.spi.CteSupport.MutationFeature.RETURNING_INTO_INSERT;
import static org.hibernate.dialect.sql.ast.spi.CteSupport.MutationFeature.SINGLE_MUTATION_PER_TABLE;
import static org.hibernate.dialect.sql.ast.spi.CteSupport.Placement.TOP_LEVEL;
import static org.hibernate.dialect.sql.ast.spi.CteSupport.RecursiveFeature.RECURSIVE;
import static org.hibernate.dialect.sql.ast.spi.MutationKind.DELETE;
import static org.hibernate.dialect.sql.ast.spi.MutationKind.INSERT;
import static org.hibernate.dialect.sql.ast.spi.MutationKind.UPDATE;
import static org.hibernate.dialect.sql.ast.spi.MutationSyntaxCapability.OUTPUT_INTO;

class DialectCapabilityLookupTests {
	@ParameterizedTest
	@MethodSource("dialects")
	void capabilityProfilesAreReused(Dialect dialect) {
		assertThat( dialect.getCteSupport() ).isNotNull().isSameAs( dialect.getCteSupport() );
		assertThat( dialect.getMutationSyntaxSupport() ).isNotNull().isSameAs( dialect.getMutationSyntaxSupport() );
	}

	private static Stream<Dialect> dialects() {
		return Stream.of(
				new CockroachDialect(),
				new DB2Dialect(),
				new H2Dialect(),
				new HANADialect(),
				new HSQLDialect(),
				new MariaDBDialect(),
				new MySQLDialect(),
				new OracleDialect(),
				new PostgreSQLDialect(),
				new SQLServerDialect(),
				new SpannerDialect(),
				new SpannerPostgreSQLDialect(),
				new SybaseASEDialect(),
				new SybaseDialect()
		);
	}

	@Test
	void mysqlRecursiveCteSupportDependsOnTheDatabaseVersion() {
		final var before = new MySQLDialect( DatabaseVersion.make( 8, 0, 13 ) );
		final var after = new MySQLDialect( DatabaseVersion.make( 8, 0, 14 ) );

		assertThat( before.getCteSupport().supports( RECURSIVE ) ).isFalse();
		assertThat( after.getCteSupport().supports( RECURSIVE ) ).isTrue();
	}

	@Test
	void hsqlCteSupportFromDatabaseMetadata() {
		final var dialect = new HSQLDialect( TestingDialectResolutionInfo.forDatabaseInfo( "HSQL Database Engine", 2, 7 ) );
		final var support = dialect.getCteSupport();

		assertThat( support.supports( RECURSIVE ) ).isTrue();
		assertThat( support.getPlacement() ).isEqualTo( TOP_LEVEL );
		assertThat( support ).isSameAs( dialect.getCteSupport() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void mutationResultsMayFeedDifferentKindsOfStatements() {
		final var db2 = new DB2Dialect().getCteSupport();
		assertThat( db2.supports( RETURNING_INTO_CTE ) ).isTrue();
		assertThat( db2.supports( RETURNING_INTO_INSERT ) ).isFalse();

		final var cockroach = new CockroachDialect().getCteSupport();
		assertThat( cockroach.supports( RETURNING_INTO_CTE ) ).isTrue();
		assertThat( cockroach.supports( RETURNING_INTO_INSERT ) ).isTrue();
		assertThat( cockroach.supports( SINGLE_MUTATION_PER_TABLE ) ).isTrue();
		assertThat( cockroach.supports( INSERT_CONFLICT ) ).isTrue();

		final var sqlServer = new SQLServerDialect().getMutationSyntaxSupport();
		assertThat( sqlServer.supports( INSERT, OUTPUT_INTO ) ).isTrue();
		assertThat( sqlServer.supports( UPDATE, OUTPUT_INTO ) ).isTrue();
		assertThat( sqlServer.supports( DELETE, OUTPUT_INTO ) ).isTrue();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void inheritedCteProfilesKeepTheSubclassCapabilities() {
		final var mariaDb = new MariaDBDialect().getCteSupport();
		assertThat( mariaDb.getPlacement() ).isEqualTo( TOP_LEVEL );
		assertThat( mariaDb.supports( RECURSIVE ) ).isTrue();

		final var postgres = new PostgreSQLDialect().getCteSupport();
		assertThat( postgres.supports( RETURNING_INTO_INSERT ) ).isTrue();
		assertThat( postgres.supports( RETURNING_INTO_CTE ) ).isTrue();
		final var spanner = new SpannerPostgreSQLDialect().getCteSupport();
		assertThat( spanner.supports( RETURNING_INTO_INSERT ) ).isFalse();
		assertThat( spanner.supports( RETURNING_INTO_CTE ) ).isFalse();
		assertThat( spanner.getPlacement() ).isEqualTo( TOP_LEVEL );
		assertThat( spanner.supports( RECURSIVE ) ).isFalse();
		assertThat( spanner.supportsCteHeaderColumnList() ).isFalse();
		assertThat( spanner.supports( INSERT_CONFLICT ) ).isTrue();
	}
}
