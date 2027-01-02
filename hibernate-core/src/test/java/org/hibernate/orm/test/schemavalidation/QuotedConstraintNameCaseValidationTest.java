package org.hibernate.orm.test.schemavalidation;

import java.util.EnumSet;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.dialect.DB2Dialect;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.HSQLDialect;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.dialect.SpannerPostgreSQLDialect;
import org.hibernate.testing.jdbc.JdbcUtils;
import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.SkipForDialect;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.hibernate.tool.hbm2ddl.SchemaExport;
import org.hibernate.tool.hbm2ddl.SchemaUpdate;
import org.hibernate.tool.hbm2ddl.SchemaValidator;
import org.hibernate.tool.schema.JdbcMetadataAccessStrategy;
import org.hibernate.tool.schema.TargetType;
import org.hibernate.tool.schema.spi.SchemaManagementException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.cfg.SchemaToolingSettings.FOREIGN_KEY_VALIDATION;
import static org.hibernate.cfg.SchemaToolingSettings.HBM2DDL_JDBC_METADATA_EXTRACTOR_STRATEGY;
import static org.hibernate.cfg.SchemaToolingSettings.INDEX_VALIDATION;
import static org.hibernate.cfg.SchemaToolingSettings.UNIQUE_KEY_VALIDATION;
import static org.hibernate.cfg.SchemaToolingSettings.UNMAPPED_OBJECT_VALIDATION;

/// Tests that schema validation distinguishes indexes and foreign keys whose quoted
/// names differ only in case, instead of combining their columns.
@ParameterizedClass
@EnumSource(JdbcMetadataAccessStrategy.class)
@TestInstance(TestInstance.Lifecycle.PER_METHOD)
@BaseUnitTest
@RequiresDialect(H2Dialect.class)
@RequiresDialect(HSQLDialect.class)
@RequiresDialect(PostgreSQLDialect.class)
@RequiresDialect(OracleDialect.class)
@RequiresDialect(DB2Dialect.class)
@SkipForDialect(dialectClass = SpannerPostgreSQLDialect.class,
		reason = "Spanner names are case-insensitive, even when quoted")
public class QuotedConstraintNameCaseValidationTest {

	private final JdbcMetadataAccessStrategy strategy;
	private StandardServiceRegistry registry;
	private Metadata existingModel;

	public QuotedConstraintNameCaseValidationTest(JdbcMetadataAccessStrategy strategy) {
		this.strategy = strategy;
	}

	@BeforeEach
	void createTables() {
		registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( HBM2DDL_JDBC_METADATA_EXTRACTOR_STRATEGY, strategy )
				.applySetting( FOREIGN_KEY_VALIDATION, "all" )
				.applySetting( INDEX_VALIDATION, "all" )
				.applySetting( UNIQUE_KEY_VALIDATION, "all" )
				.applySetting( UNMAPPED_OBJECT_VALIDATION, true )
				.build();
		existingModel = metadata( UnconstrainedChild.class );
		new SchemaExport().create( EnumSet.of( TargetType.DATABASE ), existingModel );
	}

	@AfterEach
	void dropTables() {
		try {
			new SchemaExport().drop( EnumSet.of( TargetType.DATABASE ), existingModel );
		}
		finally {
			registry.close();
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void distinguishesForeignKeys() {
		execute(
				"alter table qcn_child add constraint \"Role\" foreign key (sender) references qcn_parent (id)",
				"alter table qcn_child add constraint \"role\" foreign key (receiver) references qcn_parent (id)"
		);
		assertThatCode( () -> validate( ChildWithForeignKeys.class ) ).doesNotThrowAnyException();
		assertThatThrownBy( () -> validate( UnconstrainedChild.class ) )
				.isInstanceOf( SchemaManagementException.class )
				.hasMessageContaining( "unexpected foreign key [Role]" )
				.hasMessageContaining( "unexpected foreign key [role]" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void distinguishesUniqueIndexes() {
		execute(
				"create unique index \"Role\" on qcn_child (sender)",
				"create unique index \"role\" on qcn_child (receiver)"
		);
		assertThatCode( () -> validate( ChildWithUniqueKeys.class ) ).doesNotThrowAnyException();
		assertThatThrownBy( () -> validate( ChildWithCompositeUniqueKey.class ) )
				.isInstanceOf( SchemaManagementException.class )
				.hasMessageContaining( "Missing unique constraint named `qcn_both_uk`" )
				.hasMessageContaining( "index [Role]" )
				.hasMessageContaining( "index [role]" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void findsQuotedIndexesByExactName() {
		execute(
				"create index \"Role\" on qcn_child (sender)",
				"create index \"role\" on qcn_child (receiver)"
		);
		assertThatCode( () -> validate( ChildWithIndexes.class ) ).doesNotThrowAnyException();
		// neither index is missing, so there is nothing to create
		assertThat( update( ChildWithIndexes.class ) ).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { "role", "other" })
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void reportsAndCreatesMissingQuotedIndex(String existingName) {
		execute( "create index \"" + existingName + "\" on qcn_child (receiver)" );
		assertThatThrownBy( () -> validate( ChildWithIndex.class ) )
				.isInstanceOf( SchemaManagementException.class )
				.hasMessageContaining( "Missing index named `\"Role\"`" )
				.hasMessageContaining( "unexpected index [" + existingName + "]" );
		assertThat( update( ChildWithIndex.class ) ).isEmpty();
		execute( "drop index \"" + existingName + "\"" );
		// fails if the update did not create the index
		assertThatCode( () -> validate( ChildWithIndex.class ) ).doesNotThrowAnyException();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void createsQuotedIndexesWithExactNames() {
		assertThat( update( ChildWithIndexes.class ) ).isEmpty();
		assertThatCode( () -> validate( ChildWithIndexes.class ) ).doesNotThrowAnyException();
	}

	/// Updates the schema, and returns the errors.
	private List<?> update(Class<?> childEntity) {
		final var schemaUpdate = new SchemaUpdate();
		schemaUpdate.execute( EnumSet.of( TargetType.DATABASE ), metadata( childEntity ) );
		return schemaUpdate.getExceptions();
	}

	private void validate(Class<?> childEntity) {
		new SchemaValidator().validate( metadata( childEntity ) );
	}

	private Metadata metadata(Class<?> childEntity) {
		return new MetadataSources( registry )
				.addAnnotatedClasses( Parent.class, childEntity )
				.buildMetadata();
	}

	private void execute(String... statements) {
		JdbcUtils.withConnection( registry, connection -> {
			try ( var statement = connection.createStatement() ) {
				for ( var sql : statements ) {
					statement.execute( sql );
				}
			}
			if ( !connection.getAutoCommit() ) {
				connection.commit();
			}
		} );
	}

	@Entity(name = "Parent")
	@Table(name = "qcn_parent")
	public static class Parent {
		@Id
		private Long id;
	}

	@Entity(name = "UnconstrainedChild")
	@Table(name = "qcn_child")
	public static class UnconstrainedChild {
		@Id
		private Long id;
		@Column(name = "sender", nullable = false)
		private Long sender;
		@Column(name = "receiver", nullable = false)
		private Long receiver;
	}

	@Entity(name = "ChildWithForeignKeys")
	@Table(name = "qcn_child")
	public static class ChildWithForeignKeys {
		@Id
		private Long id;
		@ManyToOne(optional = false)
		@JoinColumn(name = "sender", nullable = false, foreignKey = @ForeignKey(name = "`Role`"))
		private Parent sender;
		@ManyToOne(optional = false)
		@JoinColumn(name = "receiver", nullable = false, foreignKey = @ForeignKey(name = "`role`"))
		private Parent receiver;
	}

	@Entity(name = "ChildWithIndex")
	@Table(name = "qcn_child", indexes = @Index(name = "`Role`", columnList = "sender"))
	public static class ChildWithIndex {
		@Id
		private Long id;
		@Column(name = "sender", nullable = false)
		private Long sender;
		@Column(name = "receiver", nullable = false)
		private Long receiver;
	}

	@Entity(name = "ChildWithIndexes")
	@Table(name = "qcn_child", indexes = {
			@Index(name = "`Role`", columnList = "sender"),
			@Index(name = "`role`", columnList = "receiver")
	})
	public static class ChildWithIndexes {
		@Id
		private Long id;
		@Column(name = "sender", nullable = false)
		private Long sender;
		@Column(name = "receiver", nullable = false)
		private Long receiver;
	}

	@Entity(name = "ChildWithUniqueKeys")
	@Table(name = "qcn_child", uniqueConstraints = {
			@UniqueConstraint(name = "qcn_sender_uk", columnNames = "sender"),
			@UniqueConstraint(name = "qcn_receiver_uk", columnNames = "receiver")
	})
	public static class ChildWithUniqueKeys {
		@Id
		private Long id;
		@Column(name = "sender", nullable = false)
		private Long sender;
		@Column(name = "receiver", nullable = false)
		private Long receiver;
	}

	@Entity(name = "ChildWithCompositeUniqueKey")
	@Table(name = "qcn_child", uniqueConstraints =
			@UniqueConstraint(name = "qcn_both_uk", columnNames = { "sender", "receiver" }))
	public static class ChildWithCompositeUniqueKey {
		@Id
		private Long id;
		@Column(name = "sender", nullable = false)
		private Long sender;
		@Column(name = "receiver", nullable = false)
		private Long receiver;
	}
}
