package org.hibernate.orm.test.schemavalidation;

import java.util.EnumSet;
import java.util.function.Consumer;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.dialect.DB2Dialect;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.HSQLDialect;
import org.hibernate.dialect.MySQLDialect;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.dialect.SQLServerDialect;
import org.hibernate.dialect.SpannerPostgreSQLDialect;
import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.hibernate.tool.hbm2ddl.SchemaExport;
import org.hibernate.tool.hbm2ddl.SchemaValidator;
import org.hibernate.tool.schema.JdbcMetadataAccessStrategy;
import org.hibernate.tool.schema.TargetType;
import org.hibernate.tool.schema.spi.SchemaManagementException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.cfg.JdbcSettings.URL;
import static org.hibernate.cfg.SchemaToolingSettings.HBM2DDL_JDBC_METADATA_EXTRACTOR_STRATEGY;
import static org.hibernate.cfg.SchemaToolingSettings.INDEX_VALIDATION;

/// Tests that schema validation resolves a quoted mapped column whose name differs only
/// in case from the existing column according to how the database compares quoted column
/// names: as another column where they are known to be compared case-sensitively, and as
/// the same column otherwise. Runs with both strategies for reading JDBC metadata, since
/// they load columns differently.
@ParameterizedClass
@EnumSource(JdbcMetadataAccessStrategy.class)
@TestInstance(TestInstance.Lifecycle.PER_METHOD)
@BaseUnitTest
public class QuotedColumnCaseValidationTest {

	private final JdbcMetadataAccessStrategy strategy;

	public QuotedColumnCaseValidationTest(JdbcMetadataAccessStrategy strategy) {
		this.strategy = strategy;
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21459")
	void validationFindsQuotedColumnByExactName() {
		withRegistry( null, registry -> assertThatCode(
				() -> validate( registry, LowerCaseCode.class, LowerCaseCode.class )
		).doesNotThrowAnyException() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21459")
	@RequiresDialect(H2Dialect.class)
	@RequiresDialect(HSQLDialect.class)
	@RequiresDialect(PostgreSQLDialect.class)
	@RequiresDialect(OracleDialect.class)
	@RequiresDialect(DB2Dialect.class)
	@SkipForDialect(dialectClass = SpannerPostgreSQLDialect.class,
			reason = "Spanner column names are case-insensitive, even when quoted")
	void validationReportsQuotedColumnDifferingInCaseWhereCaseSensitive() {
		withRegistry( null, registry -> assertThatThrownBy(
				() -> validate( registry, LowerCaseCode.class, UpperCaseCode.class )
		)
				.isInstanceOf( SchemaManagementException.class )
				.hasMessageContaining( "missing column [Code]" ) );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21459")
	@RequiresDialect(MySQLDialect.class)
	@RequiresDialect(SQLServerDialect.class)
	@RequiresDialect(SpannerPostgreSQLDialect.class)
	void validationFindsQuotedColumnDifferingInCaseWhereCaseInsensitive() {
		withRegistry( null, registry -> assertThatCode(
				() -> validate( registry, LowerCaseCode.class, UpperCaseCode.class )
		).doesNotThrowAnyException() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21459")
	@RequiresDialect(H2Dialect.class)
	void validationFindsQuotedColumnDifferingInCaseOnCaseInsensitiveH2() {
		final String url = "jdbc:h2:mem:quoted_column_case;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1";
		withRegistry( url, registry -> assertThatCode(
				() -> validate( registry, LowerCaseCode.class, UpperCaseCode.class )
		).doesNotThrowAnyException() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	@RequiresDialect(H2Dialect.class)
	void validationFindsQuotedIndexDifferingInCaseOnCaseInsensitiveH2() {
		final String url = "jdbc:h2:mem:quoted_index_case;CASE_INSENSITIVE_IDENTIFIERS=TRUE;DB_CLOSE_DELAY=-1";
		withRegistry( url, registry -> assertThatCode(
				() -> validate( registry, LowerCaseIndex.class, UpperCaseIndex.class )
		).doesNotThrowAnyException() );
	}

	private void withRegistry(String url, Consumer<StandardServiceRegistry> test) {
		final var builder = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( HBM2DDL_JDBC_METADATA_EXTRACTOR_STRATEGY, strategy )
				.applySetting( INDEX_VALIDATION, "all" );
		if ( url != null ) {
			builder.applySetting( URL, url );
		}
		try ( var registry = builder.build() ) {
			test.accept( registry );
		}
	}

	/// Creates the table of `created`, and validates the mapping of `validated` against it.
	private static void validate(StandardServiceRegistry registry, Class<?> created, Class<?> validated) {
		final var createdModel = metadata( registry, created );
		final var targetTypes = EnumSet.of( TargetType.DATABASE );
		new SchemaExport().createOnly( targetTypes, createdModel );
		try {
			new SchemaValidator().validate( metadata( registry, validated ) );
		}
		finally {
			new SchemaExport().drop( targetTypes, createdModel );
		}
	}

	private static Metadata metadata(StandardServiceRegistry registry, Class<?> entity) {
		return new MetadataSources( registry ).addAnnotatedClass( entity ).buildMetadata();
	}

	@Entity(name = "LowerCaseCode")
	@Table(name = "quoted_column_case")
	public static class LowerCaseCode {
		@Id
		private Long id;
		@Column(name = "`code`")
		private String code;
	}

	@Entity(name = "UpperCaseCode")
	@Table(name = "quoted_column_case")
	public static class UpperCaseCode {
		@Id
		private Long id;
		@Column(name = "`Code`")
		private String code;
	}

	@Entity(name = "LowerCaseIndex")
	@Table(name = "quoted_index_case", indexes = @Index(name = "`code_idx`", columnList = "code"))
	public static class LowerCaseIndex {
		@Id
		private Long id;
		@Column(name = "code")
		private String code;
	}

	@Entity(name = "UpperCaseIndex")
	@Table(name = "quoted_index_case", indexes = @Index(name = "`Code_Idx`", columnList = "code"))
	public static class UpperCaseIndex {
		@Id
		private Long id;
		@Column(name = "code")
		private String code;
	}
}
