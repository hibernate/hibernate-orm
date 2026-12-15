package org.hibernate.orm.test.namingstrategy;

import jakarta.annotation.Nonnull;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.model.relational.QualifiedTableName;
import org.hibernate.boot.model.relational.internal.SqlStringGenerationContextImpl;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.boot.pipeline.internal.source.XmlMappingSource;
import org.hibernate.boot.serial.MetadataSerialization;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.engine.config.spi.ConfigurationService;
import org.hibernate.mapping.BasicValue;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.hibernate.type.descriptor.jdbc.SqlTypedJdbcType;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.boot.model.naming.PhysicalNamingStrategyStandardImpl;
import org.hibernate.boot.model.naming.spi.PhysicalNamingContext;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.relational.naming.spi.LogicalName;
import org.hibernate.relational.naming.spi.PhysicalName;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.type.SqlTypes;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Exercises exported physical type names through real SQL and JDBC operations.
///
/// @author Steve Ebersole
@RequiresDialect(PostgreSQLDialect.class)
@RequiresDialect(value = OracleDialect.class, majorVersion = 23)
@ServiceRegistry(settings = @Setting(name = "hibernate.physical_naming_strategy",
		value = "org.hibernate.orm.test.namingstrategy.NamedSqlTypePhysicalNamingIntegrationTest$Naming"))
@DomainModel(annotatedClasses = NamedSqlTypePhysicalNamingIntegrationTest.Sample.class)
@SessionFactory
class NamedSqlTypePhysicalNamingIntegrationTest {
	@Test
	void namedTypesAndArrayHelpers(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var sample = new Sample();
			sample.id = 1;
			sample.state = State.ACTIVE;
			sample.numbers = new Integer[] { 1, 2 };
			session.persist( sample );
			final var nullArray = new Sample();
			nullArray.id = 2;
			nullArray.state = State.INACTIVE;
			session.persist( nullArray );
		} );
		try {
			scope.inTransaction( session -> {
				final var sample = session.createQuery(
						"from NamingSample where state = ACTIVE", Sample.class ).getSingleResult();
				assertThat( sample.numbers ).containsExactly( 1, 2 );
				assertThat( session.createQuery(
						"select array_position(numbers, 2) from NamingSample where id = 1", Integer.class )
						.getSingleResult() ).isEqualTo( 2 );
				assertThat( session.find( Sample.class, 2L ).numbers ).isNull();
			} );
		}
		finally {
			scope.dropData();
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
	void xmlGlobalDefaultsQualifyNamedTypesAndSurviveArchiveRestoration() throws Exception {
		final var naming = new Naming();
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( AvailableSettings.PHYSICAL_NAMING_STRATEGY, naming )
				.applySetting( AvailableSettings.HBM2DDL_AUTO, "none" )
				.applySetting( AvailableSettings.METADATA_SERIALIZATION_ENABLED, true ).build() ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata(
					registry,
					new MappingSources().addManagedClass( Sample.class ).addXmlMappingSource( XmlMappingSource.fromResource(
							"org/hibernate/orm/test/mapping/qualifier-archive-global.orm.xml"
					) )
			);
			final var environment = metadata.getDatabase().getJdbcEnvironment();
			final var support = environment.getNameQualifierSupport();
			final var expected = environment.getQualifiedObjectNameFormatter().format(
					new QualifiedTableName(
							support.supportsCatalogs() ? Identifier.toIdentifier( "archive_global_catalog" ) : null,
							support.supportsSchemas() ? Identifier.toIdentifier( "archive_global_schema" ) : null,
							Identifier.toIdentifier( "`p_State`" )
					),
					metadata.getDatabase().getDialect()
			);
			final var value = (BasicValue) metadata.getEntityBinding( Sample.class.getName() ).getProperty( "state" ).getValue();
			assertThat( ((SqlTypedJdbcType) value.resolve().getJdbcType()).getSqlTypeName() ).isEqualTo( expected );
			assertThat( value.getColumns().get( 0 ).getSqlType( metadata ) ).isEqualTo( expected );
			final var context = SqlStringGenerationContextImpl.fromConfigurationMap(
					environment,
					metadata.getDatabase(),
					registry.requireService( ConfigurationService.class ).getSettings()
			);
			assertThat( metadata.getDatabase().getAuxiliaryDatabaseObjects().stream()
					.flatMap( object -> Arrays.stream( object.sqlCreateStrings( context ) ) ).toList() )
					.anySatisfy( sql -> assertThat( sql ).contains( expected ) );
			final int calls = naming.calls;
			final var bytes = new ByteArrayOutputStream();
			MetadataSerialization.serialize( metadata ).writeTo( bytes );
			final var restored = MetadataSerialization.read( new ByteArrayInputStream( bytes.toByteArray() ) )
					.restore( registry ).getMetadata();
			final var restoredValue = (BasicValue) restored.getEntityBinding( Sample.class.getName() ).getProperty( "state" ).getValue();
			assertThat( ((SqlTypedJdbcType) restoredValue.resolve().getJdbcType()).getSqlTypeName() ).isEqualTo( expected );
			assertThat( restoredValue.getColumns().get( 0 ).getSqlType( restored ) ).isEqualTo( expected );
			assertThat( naming.calls ).isEqualTo( calls );
		}
	}

	public static class Naming extends PhysicalNamingStrategyStandardImpl {
		private int calls;
		@Override @Nonnull
		public PhysicalName toPhysicalEnumName(@Nonnull LogicalName name, @Nonnull PhysicalNamingContext context) {
			calls++;
			return context.getPhysicalNameFactory().create( "p_" + name.getText(), true );
		}

		@Override @Nonnull
		public PhysicalName toPhysicalArrayName(@Nonnull LogicalName name, @Nonnull PhysicalNamingContext context) {
			calls++;
			return context.getPhysicalNameFactory().create( "p_" + name.getText(), true );
		}

		@Override @Nonnull
		public PhysicalName toPhysicalStructName(@Nonnull LogicalName name, @Nonnull PhysicalNamingContext context) {
			calls++;
			return context.getPhysicalNameFactory().create( "p_" + name.getText(), true );
		}
	}

	enum State { ACTIVE, INACTIVE }

	@Entity(name = "NamingSample")
	static class Sample {
		@Id long id;
		@JdbcTypeCode(SqlTypes.NAMED_ENUM) State state;
		Integer[] numbers;
	}
}
