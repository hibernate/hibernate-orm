package org.hibernate.orm.test.mapping.encrypted;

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
import org.hibernate.boot.internal.BootstrapContextImpl;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import org.hibernate.boot.model.naming.internal.ColumnNameHelper;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.DialectSpecificSettings;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.dialect.SpannerPostgreSQLDialect;
import org.hibernate.encryption.spi.EncryptionKeyProvider;
import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.PhysicalTable;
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
				final var metadata = MetadataBuildingTestHelper.buildMetadata( registry, EncryptedAttributeTest.Secret.class );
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
			final var metadata = MetadataBuildingTestHelper.buildMetadata( registry, EncryptedAttributeTest.Secret.class );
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
			final var firstContext = new BootstrapContextImpl( registry );
			final var secondContext = new BootstrapContextImpl( registry );
			try {
				final var key = firstContext.getEncryptionKey();
				assertThat( firstContext.getEncryptionKey() ).isSameAs( key );
				assertThat( secondContext.getEncryptionKey() ).isNotSameAs( key );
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
				final var metadata = MetadataBuildingTestHelper.buildMetadata( registry, EncryptedAttributeTest.Secret.class );
				assertThat( metadata.getEntityBinding( EncryptedAttributeTest.Secret.class.getName() ) ).isNotNull();
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void keyProviderSuppliesWrongSize() {
		final EncryptionKeyProvider provider = () -> new byte[16];
		try ( var registry = builder().applySetting( AvailableSettings.ENCRYPTION_KEY_PROVIDER, provider ).build() ) {
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata( registry, EncryptedAttributeTest.Secret.class ) )
					.isInstanceOf( MappingException.class )
					.hasStackTraceContaining( "supplied a 16-byte key" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void unusedKeyIsNotValidated() {
		try ( var registry = builder().applySetting( AvailableSettings.ENCRYPTION_KEY, "invalid" ).build() ) {
			final var metadata = MetadataBuildingTestHelper.buildMetadata( registry, Unencrypted.class );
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
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata( registry, EncryptedAttributeTest.Secret.class ) )
					.isInstanceOf( MappingException.class )
					.hasRootCauseMessage( "@Encrypted requires 'hibernate.encryption.key' to contain a Base64-encoded random 32-byte key" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void unsupportedDialect() {
		for ( var dialect : new Class<?>[] { H2Dialect.class, SpannerPostgreSQLDialect.class } ) {
			try ( var registry = builder().applySetting( AvailableSettings.DIALECT, dialect.getName() ).build() ) {
				assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata( registry, EncryptedAttributeTest.Secret.class ) )
						.isInstanceOf( MappingException.class ).hasStackTraceContaining( "is not supported" );
			}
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
	void maskedKey() {
		try ( var registry = builder().build();
				var factory = SessionFactoryUtil.buildSessionFactory( MetadataBuildingTestHelper.buildMetadata( registry, EncryptedAttributeTest.Secret.class ) ) ) {
			assertThat( factory.getProperties() ).containsKey( AvailableSettings.ENCRYPTION_KEY );
			assertThat( factory.getProperties().get( AvailableSettings.ENCRYPTION_KEY ) )
					.isNotEqualTo( EncryptedAttributeTest.KEY );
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
