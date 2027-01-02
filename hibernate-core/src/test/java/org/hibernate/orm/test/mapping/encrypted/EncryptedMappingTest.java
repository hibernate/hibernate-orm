package org.hibernate.orm.test.mapping.encrypted;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.Length;
import org.hibernate.MappingException;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Encrypted;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.NaturalId;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.DialectSpecificSettings;
import org.hibernate.community.dialect.CUBRIDDialect;
import org.hibernate.dialect.DatabaseVersion;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.MySQLDialect;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.dialect.SpannerPostgreSQLDialect;
import org.hibernate.dialect.SybaseASEDialect;
import org.hibernate.encryption.spi.KeyManager;
import org.hibernate.testing.jdbc.ConnectionProviderDelegate;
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
				final var metadata = new MetadataSources( registry )
						.addAnnotatedClass( SizedSecret.class ).buildMetadata();
				final var table = metadata.getEntityBinding( SizedSecret.class.getName() ).getTable();
				assertThat( table.getColumn( Identifier.toIdentifier( "text" ) ).getSqlType() ).isEqualTo( "raw(146)" );
				assertThat( table.getColumn( Identifier.toIdentifier( "data" ) ).getSqlType() ).isEqualTo( "raw(82)" );
				assertThat( table.getColumn( Identifier.toIdentifier( "largeData" ) ).getSqlType() )
						.isEqualTo( extended ? "raw(8258)" : "blob" );
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21487")
	void cubridBitStorage() {
		try ( var registry = builder()
				.applySetting( AvailableSettings.DIALECT, CUBRIDDialect.class.getName() ).build() ) {
			final var metadata = new MetadataSources( registry )
					.addAnnotatedClass( EncryptedBlindIndexTest.Account.class ).buildMetadata();
			final var table = metadata.getEntityBinding( EncryptedBlindIndexTest.Account.class.getName() ).getTable();
			// CUBRID measures the length of bit varying in bits
			assertThat( table.getColumn( Identifier.toIdentifier( "email" ) ).getSqlType() )
					.isEqualTo( "bit varying(8592)" );
			assertThat( table.getColumn( Identifier.toIdentifier( "email_hmac" ) ).getSqlType() )
					.isEqualTo( "bit varying(256)" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void binaryStorage() {
		try ( var registry = builder().build() ) {
			final var metadata = new MetadataSources( registry )
					.addAnnotatedClass( SizedSecret.class ).buildMetadata();
			final var table = metadata.getEntityBinding( SizedSecret.class.getName() ).getTable();
			final var text = table.getColumn( Identifier.toIdentifier( "text" ) );
			final var data = table.getColumn( Identifier.toIdentifier( "data" ) );
			assertThat( text.getSqlTypeCode() ).isEqualTo( SqlTypes.VARBINARY );
			assertThat( data.getSqlTypeCode() ).isEqualTo( SqlTypes.VARBINARY );
			assertThat( text.getSqlType() ).isEqualTo( "bytea" );
			assertThat( data.getSqlType() ).isEqualTo( "bytea" );
			assertThat( text.getLength() ).isEqualTo( 146 );
			assertThat( data.getLength() ).isEqualTo( 82 );
			assertThat( table.getColumn( Identifier.toIdentifier( "defaultText" ) ).getLength() ).isEqualTo( 1074 );
			assertThat( table.getColumn( Identifier.toIdentifier( "defaultData" ) ).getLength() ).isEqualTo( 306 );
			assertThat( table.getColumn( Identifier.toIdentifier( "longText" ) ).getLength() ).isEqualTo( Length.LONG32 );
			assertThat( table.getColumn( Identifier.toIdentifier( "custom" ) ).getSqlType() ).isEqualTo( "custom_binary" );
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
				final var metadata = new MetadataSources( registry )
						.addAnnotatedClass( EncryptedAttributeTest.Secret.class ).buildMetadata();
				assertThat( requests ).hasValue( i );
				try ( var factory = metadata.buildSessionFactory() ) {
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
				final var metadata = new MetadataSources( registry )
						.addAnnotatedClass( EncryptedAttributeTest.Secret.class ).buildMetadata();
				try ( var factory = metadata.buildSessionFactory() ) {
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
			assertThatThrownBy( () -> new MetadataSources( registry )
					.addAnnotatedClass( EncryptedAttributeTest.Secret.class ).buildMetadata().buildSessionFactory() )
					.isInstanceOf( MappingException.class )
					.hasStackTraceContaining( "supplied a 16-byte key" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void unusedKeyIsNotValidated() {
		try ( var registry = builder().applySetting( AvailableSettings.ENCRYPTION_KEY, "invalid" ).build() ) {
			try ( var factory = new MetadataSources( registry ).addAnnotatedClass( Unencrypted.class )
					.buildMetadata().buildSessionFactory() ) {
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
			assertThatThrownBy( () -> new MetadataSources( registry )
					.addAnnotatedClass( EncryptedAttributeTest.Secret.class ).buildMetadata().buildSessionFactory() )
					.isInstanceOf( MappingException.class )
					.hasMessage( "@Encrypted requires 'hibernate.encryption.key' to contain a Base64-encoded random 32-byte key" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void rejectsLossyBinaryStorage() {
		try ( var registry = builder()
				.applySetting( AvailableSettings.DIALECT, SybaseASEDialect.class.getName() ).build() ) {
			assertThatThrownBy( () -> new MetadataSources( registry )
					.addAnnotatedClass( EncryptedAttributeTest.Secret.class ).buildMetadata() )
					.isInstanceOf( MappingException.class )
					.hasStackTraceContaining( "preserves trailing zero bytes" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void encryptionWithoutKeyRotation() {
		try ( var registry = builder()
				.applySetting( AvailableSettings.DIALECT, SpannerPostgreSQLDialect.class.getName() ).build();
				var factory = new MetadataSources( registry )
						.addAnnotatedClass( EncryptedAttributeTest.Secret.class ).buildMetadata().buildSessionFactory() ) {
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
			assertThatThrownBy( () -> new MetadataSources( registry )
					.addAnnotatedClass( EncryptedAttributeTest.Secret.class ).buildMetadata().buildSessionFactory() )
					.isInstanceOf( MappingException.class )
					.hasStackTraceContaining( "Key rotation is not supported" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void h2NeedsNoEncryptionAliases() {
		try ( var registry = builder().applySetting( AvailableSettings.DIALECT, H2Dialect.class.getName() ).build() ) {
			final var plain = new MetadataSources( registry ).addAnnotatedClass( Unencrypted.class ).buildMetadata();
			assertThat( plain.getDatabase().getAuxiliaryDatabaseObjects() ).isEmpty();
			final var encrypted = new MetadataSources( registry )
					.addAnnotatedClass( EncryptedAttributeTest.Secret.class ).buildMetadata();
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
			final var metadata = new MetadataSources( registry )
					.addAnnotatedClass( EncryptedAttributeTest.Secret.class ).buildMetadata();
			final int before = connections.get();
			try ( var factory = metadata.buildSessionFactory() ) {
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
			new MetadataSources( registry )
					.addAnnotatedClass( EncryptedAttributeTest.Secret.class ).buildMetadata();
		}
	}

	@Test
	void unsupportedType() {
		try ( var registry = builder().build() ) {
			assertThatThrownBy( () -> new MetadataSources( registry ).addAnnotatedClass( Invalid.class ).buildMetadata() )
					.isInstanceOf( MappingException.class ).hasStackTraceContaining( "requires String or byte[]" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void maskedKey() {
		try ( var registry = builder()
				.applySetting( AvailableSettings.ENCRYPTION_NEXT_KEY, EncryptedKeyRotationTest.NEW_KEY )
				.build();
				var factory = new MetadataSources( registry )
						.addAnnotatedClass( EncryptedAttributeTest.Secret.class ).buildMetadata()
						.buildSessionFactory() ) {
			final var properties = factory.getProperties();
			assertThat( properties.get( AvailableSettings.ENCRYPTION_KEY ) ).isEqualTo( "****" );
			assertThat( properties.get( AvailableSettings.ENCRYPTION_NEXT_KEY ) ).isEqualTo( "****" );
		}
	}

	@Test
	void elementCollection() {
		try ( var registry = builder().build() ) {
			assertThatThrownBy( () -> new MetadataSources( registry ).addAnnotatedClass( Owner.class ).buildMetadata() )
					.isInstanceOf( MappingException.class )
					.hasStackTraceContaining( "cannot belong to an element collection" );
		}
	}

	@Test
	void aggregateEmbeddable() {
		try ( var registry = builder().build() ) {
			assertThatThrownBy( () -> new MetadataSources( registry )
					.addAnnotatedClass( AggregateOwner.class ).buildMetadata() )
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
			final var metadata = new MetadataSources( registry )
					.addAnnotatedClass( EncryptedBlindIndexTest.Account.class ).buildMetadata();
			final var table = metadata.getEntityBinding( EncryptedBlindIndexTest.Account.class.getName() ).getTable();
			final var email = table.getColumn( Identifier.toIdentifier( "email" ) );
			final var emailIndex = table.getColumn( Identifier.toIdentifier( "email_hmac" ) );
			assertThat( emailIndex.getSqlTypeCode() ).isEqualTo( SqlTypes.VARBINARY );
			assertThat( emailIndex.getSqlType() ).isEqualTo( "bytea" );
			// the unique constraint applies to the blind index
			assertThat( email.isUnique() ).isFalse();
			assertThat( emailIndex.isUnique() ).isTrue();
			final var number = table.getColumn( Identifier.toIdentifier( "account_number" ) );
			final var numberIndex = table.getColumn( Identifier.toIdentifier( "account_number_hmac" ) );
			assertThat( table.getUniqueKeys().values() )
					.anySatisfy( key -> assertThat( key.getColumns() ).containsExactly( numberIndex ) )
					.noneSatisfy( key -> assertThat( key.getColumns() ).contains( number ) );
			final var tokenIndex = table.getColumn( Identifier.toIdentifier( "token_lookup" ) );
			assertThat( table.getIndexes().values() )
					.anySatisfy( index -> assertThat( index.getSelectables() ).containsExactly( tokenIndex ) );
			assertThat( table.getColumn( Identifier.toIdentifier( "note_hmac" ) ) ).isNull();
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void requiresIndexColumn() {
		for ( var entity : new Class<?>[] { UniqueSecret.class, NaturalIdSecret.class } ) {
			try ( var registry = builder().build() ) {
				assertThatThrownBy( () -> new MetadataSources( registry ).addAnnotatedClass( entity ).buildMetadata() )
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
			assertThatThrownBy( () -> new MetadataSources( registry ).addAnnotatedClass( Defaulted.class ).buildMetadata() )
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
