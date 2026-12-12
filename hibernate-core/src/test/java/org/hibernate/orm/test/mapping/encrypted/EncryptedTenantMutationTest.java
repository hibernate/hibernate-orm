package org.hibernate.orm.test.mapping.encrypted;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;

import org.hibernate.annotations.Encrypted;
import org.hibernate.annotations.TenantId;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.context.spi.CurrentTenantIdentifierResolver;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsEncryption.class)
@ServiceRegistry(settings = {
		@Setting(name = AvailableSettings.ENCRYPTION_KEY, value = EncryptedAttributeTest.KEY),
		@Setting(name = AvailableSettings.MULTI_TENANT_RLS_ENABLED, value = "false"),
		@Setting(name = AvailableSettings.MULTI_TENANT_IDENTIFIER_RESOLVER,
				value = "org.hibernate.orm.test.mapping.encrypted.EncryptedTenantMutationTest$Resolver")
})
@DomainModel(annotatedClasses = {
		EncryptedTenantMutationTest.Document.class,
		EncryptedTenantMutationTest.TenantSettings.class,
		EncryptedTenantMutationTest.Paper.class,
		EncryptedTenantMutationTest.SecretPaper.class
})
@SessionFactory
@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
class EncryptedTenantMutationTest {
	public static class Resolver implements CurrentTenantIdentifierResolver<Long> {
		@Override
		public Long resolveCurrentTenantIdentifier() {
			return 5L;
		}

		@Override
		public boolean validateExistingCurrentSessions() {
			return true;
		}
	}

	@BeforeAll
	void prepare(SessionFactoryScope scope) {
		EncryptionTestSupport.prepare( scope );
	}

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	void updateIdentifier(SessionFactoryScope scope) {
		assertThatThrownBy( () -> scope.inTransaction( session -> session.createMutationQuery(
				"update Document set tenant = 6L"
		).executeUpdate() ) ).hasStackTraceContaining( "Cannot change the tenant" );
	}

	@Test
	void insertIdentifier(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.createMutationQuery(
				"insert into Document (docId, tenant, note) values (1, 5L, 'first')"
		).executeUpdate() );
		scope.inTransaction( session -> session.createMutationQuery(
				"insert into Document (docId, tenant, note) select docId+1, :tenant, note from Document"
		).setParameter( "tenant", 5L ).executeUpdate() );
		scope.inSession( session -> assertThat( session.find( Document.class, new Key( 2, 5L ) ).note )
				.isEqualTo( "first" ) );
		assertThatThrownBy( () -> scope.inTransaction( session -> session.createMutationQuery(
				"insert into Document (docId, tenant, note) values (3, 6L, 'second')"
		).executeUpdate() ) ).hasStackTraceContaining( "session tenant id" );
	}

	@Test
	void tenantAsIdentifier(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.createMutationQuery(
				"insert into TenantSettings (tenant, note) values (5L, 'first')"
		).executeUpdate() );
		scope.inSession( session -> assertThat( session.find( TenantSettings.class, 5L ).note ).isEqualTo( "first" ) );
		assertThatThrownBy( () -> scope.inTransaction( session -> session.createMutationQuery(
				"update TenantSettings set tenant = 6L"
		).executeUpdate() ) ).hasStackTraceContaining( "Cannot change the tenant" );
	}

	@Test
	void updateSuperclass(SessionFactoryScope scope) {
		assertThatThrownBy( () -> scope.inTransaction( session -> session.createMutationQuery(
				"update Paper set tenant = 6L"
		).executeUpdate() ) ).hasStackTraceContaining( "Cannot change the tenant" );
	}

	@Test
	void integerLiteral(SessionFactoryScope scope) {
		scope.inTransaction( session -> assertThat( session.createMutationQuery(
				"insert into SecretPaper (id, tenant, note) values (1, 5, 'first')"
		).executeUpdate() ).isOne() );
	}

	@Test
	void integerParameter(SessionFactoryScope scope) {
		final var hql = "insert into SecretPaper (id, tenant, note) values (1, :tenant, 'first')";
		scope.inTransaction( session -> assertThat( session.createMutationQuery( hql )
				.setParameter( "tenant", 5 ).executeUpdate() ).isOne() );
		assertThatThrownBy( () -> scope.inTransaction( session -> session.createMutationQuery( hql )
				.setParameter( "tenant", 6 ).executeUpdate() ) ).hasStackTraceContaining( "session tenant id" );
	}

	record Key(int docId, Long tenant) {}

	@Entity(name = "Document")
	@IdClass(Key.class)
	static class Document {
		@Id int docId;
		@Id @TenantId Long tenant;
		@Encrypted String note;
	}

	@Entity(name = "TenantSettings")
	static class TenantSettings {
		@Id @TenantId Long tenant;
		@Encrypted String note;
	}

	@Entity(name = "Paper")
	static class Paper {
		@Id int id;
		@TenantId Long tenant;
	}

	@Entity(name = "SecretPaper")
	static class SecretPaper extends Paper {
		@Encrypted String note;
	}
}
