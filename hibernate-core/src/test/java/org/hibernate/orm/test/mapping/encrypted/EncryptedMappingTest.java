package org.hibernate.orm.test.mapping.encrypted;

import java.util.Base64;
import java.util.Set;

import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.MappingException;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Encrypted;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.NaturalId;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.boot.spi.MetadataBuilderImplementor;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.DialectSpecificSettings;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.dialect.SpannerPostgreSQLDialect;
import org.hibernate.encryption.internal.StandardEncryptionKeyProvider;
import org.hibernate.encryption.spi.EncryptionKeyProvider;
import org.hibernate.mapping.BasicValue;
import org.hibernate.type.SqlTypes;
import org.hibernate.testing.orm.junit.Jira;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EncryptedMappingTest {
	@Test
	void oracleRawStorage() {
		for ( boolean extended : new boolean[] { false, true } ) {
			try ( var registry = builder()
					.applySetting( AvailableSettings.DIALECT, OracleDialect.class.getName() )
					.applySetting( DialectSpecificSettings.ORACLE_EXTENDED_STRING_SIZE, extended ).build() ) {
				final var metadata = new MetadataSources( registry )
						.addAnnotatedClass( EncryptedAttributeTest.Secret.class ).buildMetadata();
				final var entity = metadata.getEntityBinding( EncryptedAttributeTest.Secret.class.getName() );
				for ( String name : new String[] { "text", "data" } ) {
					final var column = entity.getProperty( name ).getValue().getColumns().get( 0 );
					assertThat( column.getSqlTypeCode() ).isEqualTo( SqlTypes.VARBINARY );
					assertThat( column.getSqlType() ).isEqualTo( extended ? "raw(32767)" : "raw(2000)" );
				}
			}
		}
	}

	@Test
	void binaryStorage() {
		try ( var registry = builder().build() ) {
			final var metadata = new MetadataSources( registry )
					.addAnnotatedClass( EncryptedAttributeTest.Secret.class ).buildMetadata();
			final var entity = metadata.getEntityBinding( EncryptedAttributeTest.Secret.class.getName() );
			for ( String name : new String[] { "text", "data" } ) {
				final var value = (BasicValue) entity.getProperty( name ).getValue();
				assertThat( value.getColumns().get( 0 ).getSqlTypeCode() ).isEqualTo( SqlTypes.LONG32VARBINARY );
				assertThat( value.getColumns().get( 0 ).getSqlType() ).isEqualTo( "bytea" );
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void keyScopedToBootstrap() {
		try ( var registry = builder().build() ) {
			final var first = (MetadataBuilderImplementor) new MetadataSources( registry ).getMetadataBuilder();
			final var second = (MetadataBuilderImplementor) new MetadataSources( registry ).getMetadataBuilder();
			final var firstContext = first.getBootstrapContext();
			final var secondContext = second.getBootstrapContext();
			try {
				final var key = firstContext.getEncryptionKeys();
				assertThat( firstContext.getEncryptionKeys() ).isSameAs( key );
				assertThat( secondContext.getEncryptionKeys() ).isNotSameAs( key );
				assertThat( firstContext.getConfigurationService().getSettings() )
						.containsEntry( AvailableSettings.ENCRYPTION_KEY, EncryptedAttributeTest.KEY );
			}
			finally {
				firstContext.release();
				secondContext.release();
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void keyProviderSetting() {
		for ( Object provider : new Object[] {
				EncryptedKeyProviderTest.KeyProvider.class.getName(),
				EncryptedKeyProviderTest.KeyProvider.class,
				new EncryptedKeyProviderTest.KeyProvider()
		} ) {
			try ( var registry = builder()
					.applySetting( AvailableSettings.ENCRYPTION_KEY, "" )
					.applySetting( AvailableSettings.ENCRYPTION_KEY_PROVIDER, provider )
					.build() ) {
				final var metadata = new MetadataSources( registry )
						.addAnnotatedClass( EncryptedAttributeTest.Secret.class ).buildMetadata();
				assertThat( metadata.getEntityBinding( EncryptedAttributeTest.Secret.class.getName() ) ).isNotNull();
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void keyProviderSuppliesWrongSize() {
		final EncryptionKeyProvider provider = () -> new byte[16];
		try ( var registry = builder().applySetting( AvailableSettings.ENCRYPTION_KEY_PROVIDER, provider ).build() ) {
			assertThatThrownBy( () -> new MetadataSources( registry )
					.addAnnotatedClass( EncryptedAttributeTest.Secret.class ).buildMetadata() )
					.isInstanceOf( MappingException.class )
					.hasStackTraceContaining( "supplied a 16-byte key" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void versionedKeys() {
		final byte[] key = Base64.getDecoder().decode( EncryptedAttributeTest.KEY );
		final byte[] newKey = Base64.getDecoder().decode( EncryptedKeyRotationTest.NEW_KEY );

		final var rotated = new StandardEncryptionKeyProvider(
				" 3:" + EncryptedKeyRotationTest.NEW_KEY + ", 1:" + EncryptedAttributeTest.KEY, null );
		assertThat( rotated.getKeyVersion() ).isEqualTo( 3 );
		assertThat( rotated.getKey() ).isEqualTo( newKey );
		assertThat( rotated.getEarlierKeys() ).containsOnlyKeys( 1 );
		assertThat( rotated.getEarlierKeys().get( 1 ) ).isEqualTo( key );
		assertThat( rotated.getIndexKey() ).isEqualTo( key );

		final var unversioned = new StandardEncryptionKeyProvider( EncryptedAttributeTest.KEY, null );
		assertThat( unversioned.getKeyVersion() ).isEqualTo( 1 );
		assertThat( unversioned.getEarlierKeys() ).isEmpty();
		assertThat( unversioned.getIndexKey() ).isEqualTo( key );

		final var withIndexKey = new StandardEncryptionKeyProvider(
				"2:" + EncryptedKeyRotationTest.NEW_KEY, EncryptedAttributeTest.KEY );
		assertThat( withIndexKey.getIndexKey() ).isEqualTo( key );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void invalidVersionedKeys() {
		final String key = EncryptedAttributeTest.KEY;
		final String newKey = EncryptedKeyRotationTest.NEW_KEY;
		for ( String keys : new String[] {
				"0:" + key, "256:" + key, "x:" + key, ":" + key, "2:",
				"2:" + key + ",2:" + newKey, key + "," + newKey, "2:" + key + ",,1:" + newKey
		} ) {
			final var provider = new StandardEncryptionKeyProvider( keys, null );
			assertThatThrownBy( () -> {
				provider.getKey();
				provider.getEarlierKeys();
			} )
					.isInstanceOf( MappingException.class )
					.hasMessageNotContaining( key )
					.hasMessageNotContaining( newKey );
		}
		assertThatThrownBy( () -> new StandardEncryptionKeyProvider( key, "invalid" ).getIndexKey() )
				.isInstanceOf( MappingException.class )
				.hasMessageContaining( AvailableSettings.ENCRYPTION_INDEX_KEY );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void blindIndexRequiresIndexKey() {
		try ( var registry = builder()
				.applySetting( AvailableSettings.ENCRYPTION_KEY, "2:" + EncryptedKeyRotationTest.NEW_KEY ).build() ) {
			// with no key of version 1, there is no default index key
			assertThatThrownBy( () -> new MetadataSources( registry )
					.addAnnotatedClass( EncryptedBlindIndexTest.Account.class ).buildMetadata() )
					.isInstanceOf( MappingException.class )
					.hasStackTraceContaining( "requires an index key" );
			// which an attribute without a blind index does not need
			final var metadata = new MetadataSources( registry )
					.addAnnotatedClass( EncryptedAttributeTest.Secret.class ).buildMetadata();
			assertThat( metadata.getEntityBinding( EncryptedAttributeTest.Secret.class.getName() ) ).isNotNull();
		}
		try ( var registry = builder()
				.applySetting( AvailableSettings.ENCRYPTION_KEY, "2:" + EncryptedKeyRotationTest.NEW_KEY )
				.applySetting( AvailableSettings.ENCRYPTION_INDEX_KEY, EncryptedAttributeTest.KEY ).build() ) {
			final var metadata = new MetadataSources( registry )
					.addAnnotatedClass( EncryptedBlindIndexTest.Account.class ).buildMetadata();
			assertThat( metadata.getEntityBinding( EncryptedBlindIndexTest.Account.class.getName() ) ).isNotNull();
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void unusedKeyIsNotValidated() {
		try ( var registry = builder().applySetting( AvailableSettings.ENCRYPTION_KEY, "invalid" ).build() ) {
			final var metadata = new MetadataSources( registry ).addAnnotatedClass( Unencrypted.class ).buildMetadata();
			assertThat( metadata.getEntityBinding( Unencrypted.class.getName() ) ).isNotNull();
		}
	}

	@Entity(name = "Unencrypted")
	static class Unencrypted {
		@Id
		int id;
		String text;
	}

	@Test
	void missingKey() {
		try ( var registry = builder().applySetting( AvailableSettings.ENCRYPTION_KEY, "" ).build() ) {
			assertThatThrownBy( () -> new MetadataSources( registry )
					.addAnnotatedClass( EncryptedAttributeTest.Secret.class ).buildMetadata() )
					.isInstanceOf( MappingException.class )
					.hasRootCauseMessage( "@Encrypted requires 'hibernate.encryption.key' to contain a Base64-encoded random 32-byte key,"
							+ " or a comma-separated list of versioned keys of the form 'version:key', the current key first" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void unsupportedDialect() {
		for ( var dialect : new Class<?>[] { H2Dialect.class, SpannerPostgreSQLDialect.class } ) {
			try ( var registry = builder().applySetting( AvailableSettings.DIALECT, dialect.getName() ).build() ) {
				assertThatThrownBy( () -> new MetadataSources( registry )
						.addAnnotatedClass( EncryptedAttributeTest.Secret.class ).buildMetadata() )
						.isInstanceOf( MappingException.class ).hasStackTraceContaining( "is not supported" );
			}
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
	void maskedKey() {
		try ( var registry = builder().build();
				var factory = new MetadataSources( registry )
						.addAnnotatedClass( EncryptedAttributeTest.Secret.class ).buildMetadata()
						.buildSessionFactory() ) {
			assertThat( factory.getProperties() ).containsKey( AvailableSettings.ENCRYPTION_KEY );
			assertThat( factory.getProperties().get( AvailableSettings.ENCRYPTION_KEY ) )
					.isNotEqualTo( EncryptedAttributeTest.KEY );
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
