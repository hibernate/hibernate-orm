package org.hibernate.orm.test.envers.integration.basic;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.annotations.Encrypted;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.envers.AuditReaderFactory;
import org.hibernate.envers.Audited;

import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@RequiresDialectFeature(feature = DialectFeatureChecks.PreservesTrailingZeroBytes.class)
@ServiceRegistry(settings = @Setting(
		name = AvailableSettings.ENCRYPTION_KEY,
		value = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY="
))
@DomainModel(annotatedClasses = EncryptedAttributeTest.Secret.class)
@SessionFactory
class EncryptedAttributeTest {
	@BeforeAll
	void prepare(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var secret = new Secret();
			secret.id = 1;
			secret.secretText = "first";
			session.persist( secret );
		} );
		scope.inTransaction( session -> session.find( Secret.class, 1 ).secretText = "second" );
	}

	@AfterAll
	void clean(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void readEncryptedRevisions(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final var reader = AuditReaderFactory.get( session );
			final var revisions = reader.getRevisions( Secret.class, 1 );
			assertThat( revisions ).hasSize( 2 );
			assertThat( reader.find( Secret.class, 1, revisions.get( 0 ) ).secretText ).isEqualTo( "first" );
			assertThat( reader.find( Secret.class, 1, revisions.get( 1 ) ).secretText ).isEqualTo( "second" );
		} );
	}

	@Audited
	@Entity(name = "Secret")
	static class Secret {
		@Id
		int id;

		@Encrypted
		String secretText;
	}
}
