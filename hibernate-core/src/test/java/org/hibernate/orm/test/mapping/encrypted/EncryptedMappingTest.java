package org.hibernate.orm.test.mapping.encrypted;

import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.annotation.ElementType;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.boot.model.naming.PhysicalNamingStrategyStandardImpl;
import org.hibernate.boot.model.naming.spi.PhysicalNamingContext;
import org.hibernate.relational.naming.spi.LogicalName;
import org.hibernate.relational.naming.spi.PhysicalName;
import org.hibernate.mapping.BasicValue;

import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.Length;
import org.hibernate.MappingException;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.AttributeBinderType;
import org.hibernate.binder.AttributeBinder;
import org.hibernate.binder.AttributeBindingContext;
import org.hibernate.annotations.Encrypted;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.NaturalId;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.boot.model.naming.internal.ColumnNameHelper;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.DialectSpecificSettings;
import org.hibernate.dialect.DatabaseVersion;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.MySQLDialect;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.dialect.SpannerPostgreSQLDialect;
import org.hibernate.dialect.SybaseASEDialect;
import org.hibernate.encryption.spi.KeyManager;
import org.hibernate.testing.jdbc.ConnectionProviderDelegate;
import org.hibernate.mapping.PhysicalTable;
import org.hibernate.type.SqlTypes;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.tool.schema.spi.SchemaManagementException;
import org.hibernate.type.SqlTypes;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EncryptedMappingTest {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void oracleRawStorage() {
		for ( boolean extended : new boolean[] { false, true } ) {
			try ( var registry = builder()
					.applySetting( AvailableSettings.DIALECT, OracleDialect.class.getName() )
					.applySetting( DialectSpecificSettings.ORACLE_EXTENDED_STRING_SIZE, extended ).build() ) {
				final var metadata = MetadataBuildingTestHelper.buildMetadata( registry, SizedSecret.class );
				final var table = metadata.getEntityBinding( SizedSecret.class.getName() ).getTable();
				assertThat( table.getColumn( ColumnNameHelper.physicalName( "text", metadata.getDatabase() ) ).getSqlType() ).isEqualTo( "raw(146)" );
				assertThat( table.getColumn( ColumnNameHelper.physicalName( "data", metadata.getDatabase() ) ).getSqlType() ).isEqualTo( "raw(82)" );
				assertThat( table.getColumn( ColumnNameHelper.physicalName( "largeData", metadata.getDatabase() ) ).getSqlType() )
						.isEqualTo( extended ? "raw(8258)" : "blob" );
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void binaryStorage() {
		try ( var registry = builder().build() ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata( registry, SizedSecret.class );
			final var table = metadata.getEntityBinding( SizedSecret.class.getName() ).getTable();
			final var text = table.getColumn( ColumnNameHelper.physicalName( "text", metadata.getDatabase() ) );
			final var data = table.getColumn( ColumnNameHelper.physicalName( "data", metadata.getDatabase() ) );
			assertThat( text.getSqlTypeCode() ).isEqualTo( SqlTypes.VARBINARY );
			assertThat( data.getSqlTypeCode() ).isEqualTo( SqlTypes.VARBINARY );
			assertThat( text.getSqlType() ).isEqualTo( "bytea" );
			assertThat( data.getSqlType() ).isEqualTo( "bytea" );
			assertThat( text.getLength() ).isEqualTo( 146 );
			assertThat( data.getLength() ).isEqualTo( 82 );
			assertThat( table.getColumn( ColumnNameHelper.physicalName( "defaultText", metadata.getDatabase() ) ).getLength() ).isEqualTo( 1074 );
			assertThat( table.getColumn( ColumnNameHelper.physicalName( "defaultData", metadata.getDatabase() ) ).getLength() ).isEqualTo( 306 );
			assertThat( table.getColumn( ColumnNameHelper.physicalName( "longText", metadata.getDatabase() ) ).getLength() ).isEqualTo( Length.LONG32 );
			assertThat( table.getColumn( ColumnNameHelper.physicalName( "custom", metadata.getDatabase() ) ).getSqlType() ).isEqualTo( "custom_binary" );
		}
	}

	@Entity(name = "SizedSecret")
	static class SizedSecret {
		@Id int id;
		@Encrypted @Column(length = 20) String text;
		@Encrypted @Column(length = 16) byte[] data;
		@Encrypted @Column(length = 8192) byte[] largeData;
		@Encrypted @Column(length = Length.LONG32) String longText;
		@Encrypted String defaultText;
		@Encrypted byte[] defaultData;
		@Encrypted @Column(columnDefinition = "custom_binary") byte[] custom;
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void keyScopedToSessionFactory() {
		final var requests = new AtomicInteger();
		final KeyManager keyManager = request -> {
			requests.incrementAndGet();
			assertThat( request.version() ).isOne();
			request.supply( new byte[32] );
		};
		try ( var registry = builder()
				.applySetting( AvailableSettings.ENCRYPTION_KEY_MANAGER, keyManager )
				.disableAutoClose().build() ) {
			for ( int i = 0; i < 2; i++ ) {
				final var metadata = MetadataBuildingTestHelper.buildMetadata( registry, EncryptedAttributeTest.Secret.class );
				assertThat( requests ).hasValue( i );
				try ( var factory = SessionFactoryUtil.buildSessionFactory( metadata ) ) {
					assertThat( factory.isOpen() ).isTrue();
					assertThat( requests ).hasValue( i + 1 );
				}
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void keyManagerSetting() {
		for ( Object keyManager : new Object[] {
				KeyManagerTest.TestKeyManager.class.getName(),
				KeyManagerTest.TestKeyManager.class,
				new KeyManagerTest.TestKeyManager()
		} ) {
			try ( var registry = builder()
					.applySetting( AvailableSettings.ENCRYPTION_KEY, "" )
					.applySetting( AvailableSettings.ENCRYPTION_KEY_MANAGER, keyManager )
					.build() ) {
				final var metadata = MetadataBuildingTestHelper.buildMetadata( registry, EncryptedAttributeTest.Secret.class );
				try ( var factory = SessionFactoryUtil.buildSessionFactory( metadata ) ) {
					assertThat( factory.isOpen() ).isTrue();
					assertThat( factory.getProperties() ).containsEntry( AvailableSettings.ENCRYPTION_KEY_MANAGER, "****" );
				}
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void keyManagerSuppliesWrongSize() {
		final KeyManager keyManager = request -> request.supply( new byte[16] );
		try ( var registry = builder()
				.applySetting( AvailableSettings.ENCRYPTION_KEY_MANAGER, keyManager )
				.build() ) {
			assertThatThrownBy( () -> SessionFactoryUtil.buildSessionFactory( MetadataBuildingTestHelper.buildMetadata(
					registry,
					EncryptedAttributeTest.Secret.class
				) ) )
					.isInstanceOf( MappingException.class )
					.hasStackTraceContaining( "supplied a 16-byte key" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void unusedKeyIsNotValidated() {
		try ( var registry = builder().applySetting( AvailableSettings.ENCRYPTION_KEY, "invalid" ).build() ) {
			try ( var factory = SessionFactoryUtil.buildSessionFactory( MetadataBuildingTestHelper.buildMetadata(
					registry,
					Unencrypted.class
				) ) ) {
				assertThat( factory.isOpen() ).isTrue();
			}
		}
	}

	@Entity(name = "Unencrypted")
	static class Unencrypted {
		@Id
		int id;
		String text;
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void missingKey() {
		try ( var registry = builder().applySetting( AvailableSettings.ENCRYPTION_KEY, "" ).build() ) {
			assertThatThrownBy( () -> SessionFactoryUtil.buildSessionFactory( MetadataBuildingTestHelper.buildMetadata(
					registry,
					EncryptedAttributeTest.Secret.class
				) ) )
					.isInstanceOf( MappingException.class )
					.hasMessage( "@Encrypted requires 'hibernate.encryption.key' to contain a Base64-encoded random 32-byte key" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void rejectsLossyBinaryStorage() {
		try ( var registry = builder()
				.applySetting( AvailableSettings.DIALECT, SybaseASEDialect.class.getName() ).build() ) {
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata( registry, EncryptedAttributeTest.Secret.class ) )
					.isInstanceOf( MappingException.class )
					.hasStackTraceContaining( "preserves trailing zero bytes" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void encryptionWithoutKeyRotation() {
		try ( var registry = builder()
				.applySetting( AvailableSettings.DIALECT, SpannerPostgreSQLDialect.class.getName() ).build();
				var factory = SessionFactoryUtil.buildSessionFactory( MetadataBuildingTestHelper.buildMetadata(
						registry,
						EncryptedAttributeTest.Secret.class
				) ) ) {
			assertThatThrownBy( () -> factory.getSchemaManager().beginKeyRotation().toCompletableFuture().join() )
					.hasCauseInstanceOf( SchemaManagementException.class )
					.hasStackTraceContaining( "Key rotation is not supported" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void nextKeyRequiresRotationSupport() {
		try ( var registry = builder()
				.applySetting( AvailableSettings.DIALECT, SpannerPostgreSQLDialect.class.getName() )
				.applySetting( AvailableSettings.ENCRYPTION_NEXT_KEY, EncryptedKeyRotationTest.NEW_KEY )
				.build() ) {
			assertThatThrownBy( () -> SessionFactoryUtil.buildSessionFactory( MetadataBuildingTestHelper.buildMetadata(
					registry,
					EncryptedAttributeTest.Secret.class
			) ) )
					.isInstanceOf( MappingException.class )
					.hasStackTraceContaining( "Key rotation is not supported" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void h2NeedsNoEncryptionAliases() {
		try ( var registry = builder().applySetting( AvailableSettings.DIALECT, H2Dialect.class.getName() ).build() ) {
			final var plain = MetadataBuildingTestHelper.buildMetadata( registry, Unencrypted.class );
			assertThat( plain.getDatabase().getAuxiliaryDatabaseObjects() ).isEmpty();
			final var encrypted = MetadataBuildingTestHelper.buildMetadata( registry, EncryptedAttributeTest.Secret.class );
			assertThat( encrypted.getDatabase().getAuxiliaryDatabaseObjects() ).isEmpty();
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	@RequiresDialect(H2Dialect.class)
	void h2NeedsNoConnectionForEncryptionChecks() {
		final var connections = new AtomicInteger();
		final var provider = new ConnectionProviderDelegate() {
			@Override
			public Connection getConnection() throws SQLException {
				connections.incrementAndGet();
				return super.getConnection();
			}
		};
		try ( var registry = new StandardServiceRegistryBuilder()
				.applySetting( AvailableSettings.CONNECTION_PROVIDER, provider )
				.applySetting( AvailableSettings.ALLOW_METADATA_ON_BOOT, true )
				.applySetting( AvailableSettings.ENCRYPTION_KEY, EncryptedAttributeTest.KEY )
				.applySetting( AvailableSettings.HBM2DDL_AUTO, "none" )
				.build() ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata( registry, EncryptedAttributeTest.Secret.class );
			final int before = connections.get();
			try ( var factory = SessionFactoryUtil.buildSessionFactory( metadata ) ) {
				assertThat( factory.isOpen() ).isTrue();
				assertThat( connections ).hasValue( before );
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void mysqlBeforeLateral() {
		final var dialect = new MySQLDialect( DatabaseVersion.make( 8, 0, 13 ) );
		try ( var registry = builder().applySetting( AvailableSettings.DIALECT, dialect ).build() ) {
			MetadataBuildingTestHelper.buildMetadata( registry, EncryptedAttributeTest.Secret.class );
		}
	}

	@Test
	void unsupportedType() {
		try ( var registry = builder().build() ) {
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata( registry, Invalid.class ) )
					.isInstanceOf( MappingException.class ).hasStackTraceContaining( "requires String or byte[]" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void maskedKey() {
		try ( var registry = builder()
				.applySetting( AvailableSettings.ENCRYPTION_NEXT_KEY, EncryptedKeyRotationTest.NEW_KEY )
				.build();
				var factory = SessionFactoryUtil.buildSessionFactory( MetadataBuildingTestHelper.buildMetadata(
						registry,
						EncryptedAttributeTest.Secret.class
					) ) ) {
			final var properties = factory.getProperties();
			assertThat( properties.get( AvailableSettings.ENCRYPTION_KEY ) ).isEqualTo( "****" );
			assertThat( properties.get( AvailableSettings.ENCRYPTION_NEXT_KEY ) ).isEqualTo( "****" );
		}
	}

	@Test
	void elementCollection() {
		try ( var registry = builder().build() ) {
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata( registry, Owner.class ) )
					.isInstanceOf( MappingException.class )
					.hasStackTraceContaining( "cannot belong to an element collection" );
		}
	}

	@Test
	void aggregateEmbeddable() {
		try ( var registry = builder().build() ) {
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata( registry, AggregateOwner.class ) )
					.isInstanceOf( MappingException.class )
					.hasStackTraceContaining( "cannot belong to an aggregate embeddable" );
		}
	}

	@Embeddable
	static class Address {
		@Encrypted
		String street;
	}

	@Entity
	static class Owner {
		@Id
		int id;
		@ElementCollection
		Set<Address> addresses;
	}

	@Entity
	static class AggregateOwner {
		@Id
		int id;
		@JdbcTypeCode(SqlTypes.JSON)
		Address address;
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void blindIndexStorage() {
		try ( var registry = builder().build() ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata( registry, EncryptedBlindIndexTest.Account.class );
			final var table = metadata.getEntityBinding( EncryptedBlindIndexTest.Account.class.getName() ).getTable();
			final var email = table.getColumn( ColumnNameHelper.physicalName( "email", metadata.getDatabase() ) );
			final var emailIndex = table.getColumn( ColumnNameHelper.physicalName( "email_hmac", metadata.getDatabase() ) );
			assertThat( emailIndex.getSqlTypeCode() ).isEqualTo( SqlTypes.VARBINARY );
			assertThat( emailIndex.getSqlType() ).isEqualTo( "bytea" );
			// the unique constraint applies to the blind index
			assertThat( email.isUnique() ).isFalse();
			assertThat( emailIndex.isUnique() ).isTrue();
			final var number = table.getColumn( ColumnNameHelper.physicalName( "account_number", metadata.getDatabase() ) );
			final var numberIndex = table.getColumn( ColumnNameHelper.physicalName( "account_number_hmac", metadata.getDatabase() ) );
			assertThat( table.getUniqueKeys().values() )
					.anySatisfy( key -> assertThat( key.getColumns() ).containsExactly( numberIndex ) )
					.noneSatisfy( key -> assertThat( key.getColumns() ).contains( number ) );
			final var tokenIndex = table.getColumn( ColumnNameHelper.physicalName( "token_lookup", metadata.getDatabase() ) );
			assertThat( ( (PhysicalTable) table ).getIndexes().values() )
					.anySatisfy( index -> assertThat( index.getSelectables() ).containsExactly( tokenIndex ) );
			assertThat( table.getColumn( ColumnNameHelper.physicalName( "note_hmac", metadata.getDatabase() ) ) ).isNull();
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void requiresIndexColumn() {
		for ( var entity : new Class<?>[] { UniqueSecret.class, NaturalIdSecret.class } ) {
			try ( var registry = builder().build() ) {
				assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata( registry, entity ) )
						.isInstanceOf( MappingException.class ).hasStackTraceContaining( "must have an index column" );
			}
		}
	}

	@Entity
	static class UniqueSecret {
		@Id
		int id;
		@Encrypted
		@Column(unique = true)
		String secret;
	}

	@Entity
	static class NaturalIdSecret {
		@Id
		int id;
		@Encrypted
		@NaturalId
		String secret;
	}

	@Test
	void rejectsPlaintextDefault() {
		try ( var registry = builder().build() ) {
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata( registry, Defaulted.class ) )
					.isInstanceOf( MappingException.class ).hasStackTraceContaining( "database defaults or generated values" );
		}
	}

	@Entity
	static class Defaulted {
		@Id
		int id;
		@Encrypted
		@ColumnDefault("'plaintext'")
		String secret;
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void mixedNaturalIdUsesPhysicallyNamedBlindIndexAndExplicitConstraint() {
		try ( var registry = builder().build() ) {
			var metadata = MetadataBuildingTestHelper.buildMetadataWithPhysicalNaming(
					registry,
					new MappingSources().addManagedClass( MixedSecret.class ),
					new PrefixedColumns()
			);
			var table = metadata.getEntityBinding( MixedSecret.class.getName() ).getTable();
			assertThat( table.getColumns() ).extracting( org.hibernate.mapping.Column::getName )
					.containsExactlyInAnyOrder( "p_id", "p_tenant", "p_secret", "p_lookup" );
			var index = table.getColumns().stream().filter( column -> column.getName().equals( "p_lookup" ) )
					.findFirst().orElseThrow();
			assertThat( index.isQuoted() ).isTrue();
			assertThat( table.getUniqueKeys().values() ).singleElement().satisfies( key -> {
				assertThat( key.getName() ).isEqualTo( "uk_mixed_secret" );
				assertThat( key.getColumns() ).extracting( org.hibernate.mapping.Column::getName )
						.containsExactlyInAnyOrder( "p_tenant", "p_lookup" );
			} );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void physicalBlindIndexCollisionsAreRejected() {
		try ( var registry = builder().build() ) {
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadataWithPhysicalNaming(
					registry,
					new MappingSources().addManagedClass( CollidingSecret.class ),
					new PrefixedColumns() {
						@Override
						public PhysicalName toPhysicalColumnName(LogicalName name, PhysicalNamingContext context) {
							return context.getPhysicalNameFactory().create(
									name.getText().equals( "alias" ) ? "p_lookup" : "p_" + name.getText(),
									name.isQuoted()
							);
						}
					}
			) ).isInstanceOf( MappingException.class ).hasStackTraceContaining( "already mapped" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void composedJdbcTypeIsRejectedBeforeResolution() {
		try ( var registry = builder().build() ) {
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata( registry, ComposedTypeSecret.class ) )
					.isInstanceOf( MappingException.class )
					.hasStackTraceContaining( "cannot be combined with a custom type" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void userAttributeBinderRunsBeforeEncryptionValidation() {
		try ( var registry = builder().build() ) {
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata( registry, CustomizedSecret.class ) )
					.isInstanceOf( MappingException.class )
					.hasStackTraceContaining( "cannot be combined with a custom type" );
		}
	}

	@Retention(RetentionPolicy.RUNTIME)
	@Target(ElementType.FIELD)
	@AttributeBinderType(binder = CustomJdbcBinder.class)
	@interface CustomJdbcType {}

	public static class CustomJdbcBinder implements AttributeBinder<CustomJdbcType> {
		@Override
		public void bind(CustomJdbcType annotation, AttributeBindingContext context) {
			( (BasicValue) context.getProperty().getValue() ).setExplicitJdbcTypeCode( SqlTypes.VARCHAR );
		}
	}

	@Entity(name = "CustomizedSecret")
	static class CustomizedSecret {
		@Id int id;
		@Encrypted
		@CustomJdbcType
		String secret;
	}

	static class PrefixedColumns extends PhysicalNamingStrategyStandardImpl {
		@Override
		public PhysicalName toPhysicalColumnName(LogicalName name, PhysicalNamingContext context) {
			return context.getPhysicalNameFactory().create( "p_" + name.getText(), name.isQuoted() );
		}
	}

	@Entity(name = "MixedSecret")
	@Table(uniqueConstraints = @UniqueConstraint(name = "uk_mixed_secret", columnNames = { "tenant", "secret" }))
	static class MixedSecret {
		@Id int id;
		@NaturalId String tenant;
		@NaturalId
		@Encrypted(indexColumn = "`lookup`")
		String secret;
	}

	@Entity(name = "CollidingSecret")
	static class CollidingSecret {
		@Id int id;
		String alias;
		@Encrypted(indexColumn = "lookup")
		String secret;
	}

	@Retention(RetentionPolicy.RUNTIME)
	@Target(ElementType.FIELD)
	@JdbcTypeCode(SqlTypes.VARCHAR)
	@interface TextJdbcType {}

	@Entity(name = "ComposedTypeSecret")
	static class ComposedTypeSecret {
		@Id int id;
		@Encrypted
		@TextJdbcType
		String secret;
	}

	private static StandardServiceRegistryBuilder builder() {
		return new StandardServiceRegistryBuilder()
				.applySetting( AvailableSettings.DIALECT, PostgreSQLDialect.class.getName() )
				.applySetting( AvailableSettings.ALLOW_METADATA_ON_BOOT, false )
				.applySetting( AvailableSettings.ENCRYPTION_KEY, EncryptedAttributeTest.KEY );
	}

	@Entity
	static class Invalid {
		@Id
		int id;
		@Encrypted
		int invalid;
	}
}
